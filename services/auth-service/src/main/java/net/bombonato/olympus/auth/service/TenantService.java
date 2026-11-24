package net.bombonato.olympus.auth.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.api.PublicTenantResponse;
import net.bombonato.olympus.auth.api.TenantRequest;
import net.bombonato.olympus.auth.api.TenantResponse;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.domain.TenantBranding;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.support.Pages;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.auth.tenancy.TenantHierarchy;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.common.web.PageResponse;

@Service
public class TenantService {

    private static final String SERVICE = "auth-service";

    private final TenantRepository tenants;
    private final UserRepository users;
    private final CryptoService crypto;
    private final AuthProperties props;
    private final RefreshTokenService refreshTokens;
    private final AuditPublisher audit;

    public TenantService(TenantRepository tenants, UserRepository users, CryptoService crypto, AuthProperties props,
            RefreshTokenService refreshTokens, AuditPublisher audit) {
        this.tenants = tenants;
        this.users = users;
        this.crypto = crypto;
        this.props = props;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
    }

    /**
     * Administration list (active and locked) in tree order: every master immediately followed by its children,
     * siblings by name. A search keeps that order and each match's depth.
     */
    @Transactional(readOnly = true)
    public PageResponse<TenantResponse> list(int page, int size, String q) {
        TenantHierarchy tree = TenantHierarchy.of(tenants.findAll());
        String needle = Texts.lower(q);
        List<TenantHierarchy.Node> matches = tree.treeOrder().stream()
                .filter(node -> needle == null || contains(node.tenant().getName(), needle)
                        || contains(node.tenant().getKey(), needle))
                .toList();
        Pageable pageable = Pages.of(page, size, Sort.unsorted());
        int from = (int) Math.min(pageable.getOffset(), matches.size());
        int to = Math.min(from + pageable.getPageSize(), matches.size());
        List<TenantResponse> content = matches.subList(from, to).stream()
                .map(node -> toResponse(node.tenant(), tree))
                .toList();
        int totalPages = (matches.size() + pageable.getPageSize() - 1) / pageable.getPageSize();
        return new PageResponse<>(content, pageable.getPageNumber(), pageable.getPageSize(), matches.size(), totalPages);
    }

    /**
     * Effectively active tenants in tree order (selectors). Locked tenants and the children of a locked master stay
     * on {@link #list} (the administration screen).
     */
    @Transactional(readOnly = true)
    public List<TenantResponse> all() {
        TenantHierarchy tree = TenantHierarchy.of(tenants.findAll());
        return tree.treeOrder().stream()
                .filter(node -> tree.isEffectivelyActive(node.tenant().getId()))
                .map(node -> toResponse(node.tenant(), tree))
                .toList();
    }

    @Transactional(readOnly = true)
    public TenantResponse get(UUID id) {
        return toResponse(require(id));
    }

    /** Pre-login branding of the tenant {@code key}, or of the default tenant when no key is given. */
    @Transactional(readOnly = true)
    public PublicTenantResponse publicBranding(String key) {
        String normalized = Texts.lower(key);
        String lookup = normalized == null ? Texts.lower(props.getDefaultTenant()) : normalized;
        Tenant tenant = lookup == null ? null : tenants.findByKey(lookup).orElse(null);
        // A child of a locked master answers exactly like a locked tenant: the hierarchy is never exposed here.
        if (tenant == null || !treeWith(tenant).isEffectivelyActive(tenant.getId())) {
            throw ApiException.notFound("Tenant");
        }
        return Views.publicTenant(tenant);
    }

    @Transactional
    public TenantResponse create(TenantRequest request) {
        String key = Texts.lower(request.key());
        if (key == null) {
            throw ApiException.badRequest("Tenant key is required");
        }
        if (tenants.findByKey(key).isPresent()) {
            throw ApiException.conflict("Tenant key already exists");
        }
        Tenant tenant = new Tenant();
        tenant.setKey(key);
        tenant.setName(request.name().trim());
        applyBranding(tenant, request, true);
        tenant.setStatus(RecordStatus.ACTIVE);
        apply(tenant, request, true);
        applyParent(tenant, request.parentTenantId(), key);
        tenant.setCreatedBy(CurrentUser.get().username());
        tenants.save(tenant);
        audit.record(SERVICE, "Tenant", tenant.getId(), "CREATE", "key=" + key + brandingDetail(tenant)
                + parentDetail(tenant));
        return toResponse(tenant);
    }

    @Transactional
    public TenantResponse update(UUID id, TenantRequest request) {
        Tenant tenant = require(id);
        String key = Texts.lower(request.key());
        if (key == null) {
            throw ApiException.badRequest("Tenant key is required");
        }
        if (isDefault(tenant) && !tenant.getKey().equals(key)) {
            throw ApiException.conflict("The default tenant key cannot be changed");
        }
        if (tenants.existsByKeyAndIdNot(key, tenant.getId())) {
            throw ApiException.conflict("Tenant key already exists");
        }
        UUID previousParent = tenant.getParentTenantId();
        tenant.setKey(key);
        tenant.setName(request.name().trim());
        applyBranding(tenant, request, false);
        apply(tenant, request, false);
        applyParent(tenant, request.parentTenantId(), key);
        tenant.setUpdatedBy(CurrentUser.get().username());
        if (!Objects.equals(previousParent, tenant.getParentTenantId())) {
            revokeIfBlocked(tenant);
        }
        audit.record(SERVICE, "Tenant", tenant.getId(), "UPDATE", "key=" + key + brandingDetail(tenant)
                + parentDetail(tenant));
        return toResponse(tenant);
    }

    /**
     * Locks the tenant. Its descendants become effectively locked too (their own status is kept), so the sessions of
     * the whole subtree are revoked.
     */
    @Transactional
    public TenantResponse lock(UUID id) {
        Tenant tenant = require(id);
        tenant.setStatus(RecordStatus.LOCKED);
        tenant.setUpdatedBy(CurrentUser.get().username());
        Instant now = Instant.now();
        refreshTokens.revokeAllForTenant(tenant.getId(), now);
        List<Tenant> descendants = treeWith(tenant).descendants(tenant.getId());
        descendants.forEach(child -> refreshTokens.revokeAllForTenant(child.getId(), now));
        audit.record(SERVICE, "Tenant", tenant.getId(), "LOCK", "key=" + tenant.getKey()
                + (descendants.isEmpty() ? "" : ", blockedChildren=" + descendants.size()));
        return toResponse(tenant);
    }

    /** Unlocks the tenant; children get back their own status (a child locked on its own stays locked). */
    @Transactional
    public TenantResponse unlock(UUID id) {
        Tenant tenant = require(id);
        tenant.setStatus(RecordStatus.ACTIVE);
        tenant.setUpdatedBy(CurrentUser.get().username());
        audit.record(SERVICE, "Tenant", tenant.getId(), "UNLOCK", "key=" + tenant.getKey());
        return toResponse(tenant);
    }

    /** Refused for the default tenant, a tenant that is some user's home, and a master that still has children. */
    @Transactional
    public void delete(UUID id) {
        Tenant tenant = require(id);
        if (isDefault(tenant)) {
            throw ApiException.conflict("The default tenant cannot be deleted");
        }
        if (users.countByTenantId(tenant.getId()) > 0) {
            throw ApiException.conflict("Tenant has users and cannot be deleted");
        }
        if (!treeWith(tenant).children(tenant.getId()).isEmpty()) {
            throw ApiException.conflict("Tenant has child tenants: move or delete them first");
        }
        audit.record(SERVICE, "Tenant", tenant.getId(), "DELETE", "key=" + tenant.getKey());
        tenants.delete(tenant);
    }

    private void apply(Tenant tenant, TenantRequest request, boolean create) {
        if (request.showAds() != null) {
            tenant.setShowAds(request.showAds());
        } else if (create) {
            tenant.setShowAds(false);
        }
        if (request.adClient() != null || create) {
            tenant.setAdClient(Texts.trimToNull(request.adClient()));
        }
        if (request.adSlot() != null || create) {
            tenant.setAdSlot(Texts.trimToNull(request.adSlot()));
        }
        if (request.analyticsId() != null || create) {
            tenant.setAnalyticsId(Texts.trimToNull(request.analyticsId()));
        }
        if (request.sendAuthEmail() != null) {
            tenant.setSendAuthEmail(request.sendAuthEmail());
        } else if (create) {
            tenant.setSendAuthEmail(false);
        }
        if (request.emailUseTenantConfig() != null) {
            tenant.setEmailUseTenantConfig(request.emailUseTenantConfig());
        } else if (create) {
            tenant.setEmailUseTenantConfig(false);
        }
        if (request.emailFrom() != null || create) {
            tenant.setEmailFrom(Texts.trimToNull(request.emailFrom()));
        }
        if (request.smtpHost() != null || create) {
            tenant.setSmtpHost(Texts.trimToNull(request.smtpHost()));
        }
        if (request.smtpPort() != null || create) {
            tenant.setSmtpPort(request.smtpPort());
        }
        if (request.smtpUsername() != null || create) {
            tenant.setSmtpUsername(Texts.trimToNull(request.smtpUsername()));
        }
        if (request.smtpTls() != null) {
            tenant.setSmtpTls(request.smtpTls());
        } else if (create) {
            tenant.setSmtpTls(true);
        }
        if (!Texts.blank(request.smtpPassword())) {
            tenant.setSmtpPasswordEnc(crypto.encrypt(request.smtpPassword()));
        }
    }

    /** Blank values keep the current branding on update and take the defaults on create. */
    private void applyBranding(Tenant tenant, TenantRequest request, boolean create) {
        if (!Texts.blank(request.appName())) {
            String name = TenantBranding.cleanAppName(request.appName());
            if (name == null) {
                throw ApiException.badRequest("appName must have 1-" + TenantBranding.MAX_APP_NAME_LENGTH
                        + " characters and no control characters");
            }
            tenant.setAppName(name);
        } else if (create) {
            tenant.setAppName(TenantBranding.DEFAULT_APP_NAME);
        }
        if (!Texts.blank(request.paletteId())) {
            String palette = request.paletteId().trim().toLowerCase(Locale.ROOT);
            if (!TenantBranding.isPalette(palette)) {
                throw ApiException.badRequest("Unknown paletteId '" + request.paletteId() + "'");
            }
            tenant.setPaletteId(palette);
        } else if (create) {
            tenant.setPaletteId(TenantBranding.DEFAULT_PALETTE_ID);
        }
        if (!Texts.blank(request.iconId())) {
            String icon = request.iconId().trim().toLowerCase(Locale.ROOT);
            if (!TenantBranding.isIcon(icon)) {
                throw ApiException.badRequest("Unknown iconId '" + request.iconId() + "'");
            }
            tenant.setIconId(icon);
        } else if (create) {
            tenant.setIconId(TenantBranding.DEFAULT_ICON_ID);
        }
    }

    /**
     * Sets the master. It must exist and must not make the tenant its own ancestor; the default tenant stays at the top
     * (otherwise locking a master would lock the tenant rootuser signs in to).
     */
    private void applyParent(Tenant tenant, UUID parentId, String key) {
        if (parentId == null) {
            tenant.setParentTenantId(null);
            return;
        }
        if (key.equals(Texts.lower(props.getDefaultTenant()))) {
            throw ApiException.badRequest("The default tenant cannot have a master tenant");
        }
        if (parentId.equals(tenant.getId())) {
            throw ApiException.badRequest("A tenant cannot be its own master");
        }
        Tenant parent = tenants.findById(parentId).orElseThrow(() -> ApiException.badRequest("Unknown master tenant"));
        if (tenant.getId() != null && treeWith(tenant).wouldCreateCycle(tenant.getId(), parent.getId())) {
            throw ApiException.badRequest("The master tenant cannot be one of this tenant's descendants");
        }
        tenant.setParentTenantId(parent.getId());
    }

    /** After a re-parent: a subtree that is now under a locked master must not keep acting through refresh tokens. */
    private void revokeIfBlocked(Tenant tenant) {
        TenantHierarchy tree = treeWith(tenant);
        if (tree.blockingAncestor(tenant.getId()) == null && !tree.reachesCycle(tenant.getId())) {
            return;
        }
        Instant now = Instant.now();
        refreshTokens.revokeAllForTenant(tenant.getId(), now);
        tree.descendants(tenant.getId()).forEach(child -> refreshTokens.revokeAllForTenant(child.getId(), now));
    }

    private static String parentDetail(Tenant tenant) {
        return tenant.getParentTenantId() == null ? "" : ", parentTenantId=" + tenant.getParentTenantId();
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    /** Hierarchy of every stored tenant with {@code tenant}'s in-memory state (it may be new or just changed). */
    private TenantHierarchy treeWith(Tenant tenant) {
        List<Tenant> all = new ArrayList<>(tenants.findAll());
        all.removeIf(other -> other.getId() != null && other.getId().equals(tenant.getId()));
        all.add(tenant);
        return TenantHierarchy.of(all);
    }

    private static String brandingDetail(Tenant tenant) {
        return ", appName=" + tenant.getAppName() + ", paletteId=" + tenant.getPaletteId()
                + ", iconId=" + tenant.getIconId();
    }

    private boolean isDefault(Tenant tenant) {
        return tenant.getKey() != null && tenant.getKey().equals(Texts.lower(props.getDefaultTenant()));
    }

    private Tenant require(UUID id) {
        return tenants.findById(id).orElseThrow(() -> ApiException.notFound("Tenant"));
    }

    private TenantResponse toResponse(Tenant tenant) {
        return toResponse(tenant, treeWith(tenant));
    }

    private TenantResponse toResponse(Tenant tenant, TenantHierarchy tree) {
        return Views.tenant(tenant, users.countByTenantId(tenant.getId()), tree, isDefault(tenant));
    }
}
