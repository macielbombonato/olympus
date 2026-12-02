package net.bombonato.olympus.auth.sso;

import java.net.URI;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.api.PublicSsoProvider;
import net.bombonato.olympus.auth.api.SsoProviderRequest;
import net.bombonato.olympus.auth.api.SsoProviderResponse;
import net.bombonato.olympus.auth.config.SsoProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.SsoProviderType;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.SsoProviderRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.auth.tenancy.TenantHierarchy;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

/**
 * SSO provider administration ({@code SSO_MANAGE}) and the public pre-login list.
 * <ul>
 *   <li>Tenant providers are visible/editable only for tenants the operator may access ({@link TenantAccessService}).</li>
 *   <li>Global providers are visible to every {@code SSO_MANAGE} holder, but creating one, editing/deleting one, or
 *       flipping the {@code global} flag either way requires {@code SSO_GLOBAL_MANAGE} (403 otherwise).</li>
 *   <li>The client secret is write-only: responses only say whether one is stored; a blank secret on update keeps it.</li>
 * </ul>
 */
@Service
public class SsoProviderService {

    /** Path segments under {@code /sso} that a provider key would shadow. */
    static final Set<String> RESERVED_KEYS = Set.of("providers", "public", "session");
    private static final String SERVICE = "auth-service";
    private static final String TENANT_KEY_PATTERN = "^[a-z0-9][a-z0-9-]{0,62}$";
    private static final Comparator<SsoProvider> ORDER = Comparator
            .comparing((SsoProvider p) -> p.getDisplayName() == null ? "" : p.getDisplayName().toLowerCase(Locale.ROOT))
            .thenComparing(SsoProvider::getKey, Comparator.nullsLast(Comparator.naturalOrder()));

    private final SsoProviderRepository providers;
    private final UserRepository users;
    private final TenantRepository tenants;
    private final TenantAccessService tenantAccess;
    private final CryptoService crypto;
    private final SsoUrls urls;
    private final SsoProperties props;
    private final AuditPublisher audit;

    public SsoProviderService(SsoProviderRepository providers, UserRepository users, TenantRepository tenants,
            TenantAccessService tenantAccess, CryptoService crypto, SsoUrls urls, SsoProperties props,
            AuditPublisher audit) {
        this.providers = providers;
        this.users = users;
        this.tenants = tenants;
        this.tenantAccess = tenantAccess;
        this.crypto = crypto;
        this.urls = urls;
        this.props = props;
        this.audit = audit;
    }

    /**
     * Enabled global providers, plus the enabled providers of {@code tenantKey} when it is an effectively active tenant.
     * Unknown and blocked tenants answer like "no tenant" (only globals), and nothing but key, label and start URL is
     * exposed. A global provider's start URL carries the typed tenant so the session lands there, as in local login.
     */
    @Transactional(readOnly = true)
    public List<PublicSsoProvider> publicProviders(String tenantKey) {
        String key = Texts.lower(tenantKey);
        boolean wellFormed = key != null && key.matches(TENANT_KEY_PATTERN);
        TenantHierarchy tree = tenantAccess.hierarchy();
        UUID tenantId = wellFormed ? tenants.findByKey(key).map(Tenant::getId).filter(tree::isEffectivelyActive).orElse(null)
                : null;
        String tenantParam = wellFormed ? "?tenant=" + key : "";
        return providers.findAll().stream()
                .filter(SsoProvider::isEnabled)
                .filter(p -> p.isGlobal() || (tenantId != null && tenantId.equals(p.getTenantId())))
                .sorted(ORDER)
                .map(p -> new PublicSsoProvider(p.getKey(), p.getDisplayName(),
                        SsoUrls.startPath(p.getKey()) + (p.isGlobal() ? tenantParam : "")))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SsoProviderResponse> list() {
        Operator operator = operator();
        Map<UUID, Tenant> byId = tenantsById();
        return providers.findAll().stream()
                .filter(p -> visible(operator, p))
                .sorted(ORDER)
                .map(p -> toResponse(p, operator, byId))
                .toList();
    }

    @Transactional(readOnly = true)
    public SsoProviderResponse get(UUID id) {
        Operator operator = operator();
        return toResponse(requireVisible(operator, id), operator, tenantsById());
    }

    @Transactional
    public SsoProviderResponse create(SsoProviderRequest request) {
        Operator operator = operator();
        String key = validKey(request.key());
        requireScope(operator, request.global(), request.tenantId());
        if (providers.existsByKey(key)) {
            throw ApiException.conflict("SSO provider key already exists");
        }
        SsoProvider provider = new SsoProvider();
        provider.setKey(key);
        apply(provider, request);
        provider.setCreatedBy(operator.principal().username());
        providers.save(provider);
        audit.record(SERVICE, "SsoProvider", provider.getId(), "CREATE", detail(provider));
        return toResponse(provider, operator, tenantsById());
    }

    @Transactional
    public SsoProviderResponse update(UUID id, SsoProviderRequest request) {
        Operator operator = operator();
        SsoProvider provider = requireVisible(operator, id);
        if (provider.isGlobal() && !operator.canGlobal()) {
            throw globalForbidden();
        }
        String key = validKey(request.key());
        requireScope(operator, request.global(), request.tenantId());
        if (providers.existsByKeyAndIdNot(key, provider.getId())) {
            throw ApiException.conflict("SSO provider key already exists");
        }
        provider.setKey(key);
        apply(provider, request);
        provider.setUpdatedBy(operator.principal().username());
        audit.record(SERVICE, "SsoProvider", provider.getId(), "UPDATE", detail(provider));
        return toResponse(provider, operator, tenantsById());
    }

    /** Deleting a provider also deletes its {@code sso_identity} links (foreign key cascade). */
    @Transactional
    public void delete(UUID id) {
        Operator operator = operator();
        SsoProvider provider = requireVisible(operator, id);
        if (provider.isGlobal() && !operator.canGlobal()) {
            throw globalForbidden();
        }
        audit.record(SERVICE, "SsoProvider", provider.getId(), "DELETE", "key=" + provider.getKey());
        providers.delete(provider);
    }

    private void apply(SsoProvider provider, SsoProviderRequest request) {
        provider.setType(parseType(request.type()));
        provider.setDisplayName(request.displayName().trim());
        provider.setIssuerUri(validIssuer(request.issuerUri()));
        provider.setClientId(request.clientId().trim());
        if (!Texts.blank(request.clientSecret())) {
            provider.setClientSecretEnc(crypto.encrypt(request.clientSecret().trim()));
        }
        provider.setScopes(SsoScopes.normalize(request.scopes()));
        provider.setEnabled(request.enabled());
        provider.setGlobal(request.global());
        provider.setTenantId(request.global() ? null : request.tenantId());
        provider.setAllowedHostedDomain(Texts.lower(request.allowedHostedDomain()));
    }

    private static void requireScope(Operator operator, boolean global, UUID tenantId) {
        if (global) {
            if (!operator.canGlobal()) {
                throw globalForbidden();
            }
            return;
        }
        if (tenantId == null) {
            throw ApiException.badRequest("tenantId is required for a provider that is not global");
        }
        if (!operator.tenantIds().contains(tenantId)) {
            throw ApiException.forbidden("Tenant is not authorized for this user");
        }
    }

    private static ApiException globalForbidden() {
        return ApiException.forbidden(CorePermission.SSO_GLOBAL_MANAGE.name() + " is required for global SSO providers");
    }

    private static String validKey(String raw) {
        String key = Texts.lower(raw);
        if (key == null || !key.matches(TENANT_KEY_PATTERN)) {
            throw ApiException.badRequest("Invalid SSO provider key");
        }
        if (RESERVED_KEYS.contains(key)) {
            throw ApiException.badRequest("SSO provider key '" + key + "' is reserved");
        }
        return key;
    }

    private static SsoProviderType parseType(String raw) {
        if (Texts.blank(raw)) {
            return SsoProviderType.OIDC;
        }
        try {
            return SsoProviderType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Unknown SSO provider type '" + raw + "'");
        }
    }

    /** Absolute HTTPS URL without query/fragment (HTTP only with {@code olympus.auth.sso.allow-insecure-issuer}). */
    private String validIssuer(String raw) {
        String issuer = raw == null ? "" : raw.trim();
        URI uri;
        try {
            uri = URI.create(issuer);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Invalid issuer URI");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean schemeOk = "https".equals(scheme) || ("http".equals(scheme) && props.isAllowInsecureIssuer());
        if (!schemeOk || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw ApiException.badRequest("The issuer URI must be an absolute https:// URL without query or fragment");
        }
        return issuer;
    }

    private boolean visible(Operator operator, SsoProvider provider) {
        return provider.isGlobal() || (provider.getTenantId() != null && operator.tenantIds().contains(provider.getTenantId()));
    }

    /** 404 for providers outside the operator's tenants: their existence is not revealed. */
    private SsoProvider requireVisible(Operator operator, UUID id) {
        return providers.findById(id).filter(p -> visible(operator, p))
                .orElseThrow(() -> ApiException.notFound("SSO provider"));
    }

    private Operator operator() {
        OlympusPrincipal principal = CurrentUser.get();
        AppUser user = users.findById(principal.userId()).orElseThrow(() -> ApiException.forbidden("Unknown user"));
        Set<UUID> ids = tenantAccess.accessible(user).stream()
                .map(node -> node.tenant().getId())
                .collect(Collectors.toSet());
        return new Operator(principal, ids, principal.has(CorePermission.SSO_GLOBAL_MANAGE.name()));
    }

    private Map<UUID, Tenant> tenantsById() {
        Map<UUID, Tenant> byId = new HashMap<>();
        tenants.findAll().forEach(t -> byId.put(t.getId(), t));
        return byId;
    }

    private SsoProviderResponse toResponse(SsoProvider p, Operator operator, Map<UUID, Tenant> byId) {
        Tenant tenant = p.getTenantId() == null ? null : byId.get(p.getTenantId());
        return new SsoProviderResponse(p.getId(), p.getKey(), p.getType().name(), p.getDisplayName(), p.getIssuerUri(),
                p.getClientId(), !Texts.blank(p.getClientSecretEnc()), p.getScopes(), p.isEnabled(), p.isGlobal(),
                p.getTenantId(), tenant == null ? null : tenant.getKey(), tenant == null ? null : tenant.getName(),
                p.getAllowedHostedDomain(), urls.redirectUri(p.getKey()), !p.isGlobal() || operator.canGlobal(),
                p.getCreatedAt(), p.getUpdatedAt());
    }

    private static String detail(SsoProvider p) {
        return "key=" + p.getKey() + ", type=" + p.getType() + ", enabled=" + p.isEnabled() + ", global=" + p.isGlobal()
                + (p.getTenantId() == null ? "" : ", tenantId=" + p.getTenantId()) + ", issuer=" + p.getIssuerUri();
    }

    private record Operator(OlympusPrincipal principal, Set<UUID> tenantIds, boolean canGlobal) {
    }
}
