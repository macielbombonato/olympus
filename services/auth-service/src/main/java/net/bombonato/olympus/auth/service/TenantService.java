package net.bombonato.olympus.auth.service;

import java.time.Instant;
import java.util.Locale;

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

    @Transactional(readOnly = true)
    public PageResponse<TenantResponse> list(int page, int size, String q) {
        var result = tenants.search(Pages.like(q), Pages.of(page, size, Sort.by("name")));
        return PageResponse.of(result, this::toResponse);
    }

    /** Active tenants, by name. Locked tenants stay on {@link #list} (the administration screen). */
    @Transactional(readOnly = true)
    public java.util.List<TenantResponse> all() {
        return tenants.findAllByStatusOrderByNameAsc(RecordStatus.ACTIVE).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public TenantResponse get(java.util.UUID id) {
        return toResponse(require(id));
    }

    /** Pre-login branding of the tenant {@code key}, or of the default tenant when no key is given. */
    @Transactional(readOnly = true)
    public PublicTenantResponse publicBranding(String key) {
        String normalized = Texts.lower(key);
        String lookup = normalized == null ? Texts.lower(props.getDefaultTenant()) : normalized;
        Tenant tenant = lookup == null ? null : tenants.findByKey(lookup).orElse(null);
        if (tenant == null || tenant.getStatus() != RecordStatus.ACTIVE) {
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
        tenant.setCreatedBy(CurrentUser.get().username());
        tenants.save(tenant);
        audit.record(SERVICE, "Tenant", tenant.getId(), "CREATE", "key=" + key + brandingDetail(tenant));
        return toResponse(tenant);
    }

    @Transactional
    public TenantResponse update(java.util.UUID id, TenantRequest request) {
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
        tenant.setKey(key);
        tenant.setName(request.name().trim());
        applyBranding(tenant, request, false);
        apply(tenant, request, false);
        tenant.setUpdatedBy(CurrentUser.get().username());
        audit.record(SERVICE, "Tenant", tenant.getId(), "UPDATE", "key=" + key + brandingDetail(tenant));
        return toResponse(tenant);
    }

    @Transactional
    public TenantResponse lock(java.util.UUID id) {
        Tenant tenant = require(id);
        tenant.setStatus(RecordStatus.LOCKED);
        tenant.setUpdatedBy(CurrentUser.get().username());
        refreshTokens.revokeAllForTenant(tenant.getId(), Instant.now());
        audit.record(SERVICE, "Tenant", tenant.getId(), "LOCK", "key=" + tenant.getKey());
        return toResponse(tenant);
    }

    @Transactional
    public TenantResponse unlock(java.util.UUID id) {
        Tenant tenant = require(id);
        tenant.setStatus(RecordStatus.ACTIVE);
        tenant.setUpdatedBy(CurrentUser.get().username());
        audit.record(SERVICE, "Tenant", tenant.getId(), "UNLOCK", "key=" + tenant.getKey());
        return toResponse(tenant);
    }

    @Transactional
    public void delete(java.util.UUID id) {
        Tenant tenant = require(id);
        if (isDefault(tenant)) {
            throw ApiException.conflict("The default tenant cannot be deleted");
        }
        if (users.countByTenantId(tenant.getId()) > 0) {
            throw ApiException.conflict("Tenant has users and cannot be deleted");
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

    private static String brandingDetail(Tenant tenant) {
        return ", appName=" + tenant.getAppName() + ", paletteId=" + tenant.getPaletteId()
                + ", iconId=" + tenant.getIconId();
    }

    private boolean isDefault(Tenant tenant) {
        return tenant.getKey() != null && tenant.getKey().equals(Texts.lower(props.getDefaultTenant()));
    }

    private Tenant require(java.util.UUID id) {
        return tenants.findById(id).orElseThrow(() -> ApiException.notFound("Tenant"));
    }

    private TenantResponse toResponse(Tenant tenant) {
        return Views.tenant(tenant, users.countByTenantId(tenant.getId()));
    }
}
