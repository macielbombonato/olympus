package net.bombonato.olympus.auth.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.api.TokenResponse;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PasswordResetToken;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.PasswordResetTokenRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.ActiveKey;
import net.bombonato.olympus.auth.security.IssuedRefresh;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.PasswordPolicy;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.RefreshTokenReuseException;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.security.TokenHasher;
import net.bombonato.olympus.auth.support.AuditSupport;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.auth.tenancy.TenantHierarchy;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

@Service
public class AuthService {

    private static final Duration RESET_TTL = Duration.ofHours(1);
    private static final String SERVICE = "auth-service";

    private final UserRepository users;
    private final TenantRepository tenants;
    private final PasswordResetTokenRepository resets;
    private final org.springframework.security.crypto.password.PasswordEncoder encoder;
    private final PermissionResolver permissions;
    private final JwtService jwt;
    private final SigningKeyProvider keys;
    private final RefreshTokenService refreshTokens;
    private final AuthProperties props;
    private final OlympusProperties olympus;
    private final AuditPublisher audit;
    private final MailService mail;
    private final TenantAccessService tenantAccess;
    private final String dummyHash;

    public AuthService(UserRepository users, TenantRepository tenants, PasswordResetTokenRepository resets,
            org.springframework.security.crypto.password.PasswordEncoder encoder, PermissionResolver permissions,
            JwtService jwt, SigningKeyProvider keys, RefreshTokenService refreshTokens, AuthProperties props,
            OlympusProperties olympus, AuditPublisher audit, MailService mail, TenantAccessService tenantAccess) {
        this.users = users;
        this.tenants = tenants;
        this.resets = resets;
        this.encoder = encoder;
        this.permissions = permissions;
        this.jwt = jwt;
        this.keys = keys;
        this.refreshTokens = refreshTokens;
        this.props = props;
        this.olympus = olympus;
        this.audit = audit;
        this.mail = mail;
        this.tenantAccess = tenantAccess;
        this.dummyHash = encoder.encode("olympus-dummy-password");
    }

    @Transactional
    public TokenResponse login(String usernameOrEmail, String password, String tenantKey, String ip, String userAgent) {
        String login = Texts.lower(usernameOrEmail);
        AppUser user = login == null ? null : users.findByUsername(login).or(() -> users.findByEmail(login)).orElse(null);
        boolean matches = password != null && user != null
                ? safeMatches(password, user.getPasswordHash())
                : safeMatches(password == null ? "" : password, dummyHash);
        if (user == null || !matches) {
            throw invalid();
        }
        return startSession(user, loginTarget(user, tenantKey), ip, userAgent, "ip=" + (ip == null ? "" : ip));
    }

    /**
     * Session for a user already authenticated by an SSO provider ({@code SsoLoginService}). Same rules and the same
     * issuance/audit path as {@link #login}: the user must be active and may only land on a tenant they can enter.
     * {@code fixedTenantId} (tenant-scoped provider) wins over {@code tenantKey}; with neither, the home tenant.
     */
    @Transactional
    public TokenResponse ssoLogin(AppUser user, UUID fixedTenantId, String tenantKey, String providerKey,
            String ip, String userAgent) {
        if (user == null) {
            throw invalid();
        }
        Tenant target = fixedTenantId == null ? loginTarget(user, tenantKey) : tenants.findById(fixedTenantId).orElse(null);
        return startSession(user, target, ip, userAgent, "ip=" + (ip == null ? "" : ip) + ", sso=" + providerKey);
    }

    /** No key = the home tenant; a key must name a tenant the user may enter (authorized, inherited or any for root). */
    private Tenant loginTarget(AppUser user, String tenantKey) {
        return Texts.blank(tenantKey) ? user.getTenant() : tenants.findByKey(Texts.lower(tenantKey)).orElse(null);
    }

    private TokenResponse startSession(AppUser user, Tenant target, String ip, String userAgent, String auditDetail) {
        if (user.getStatus() != RecordStatus.ACTIVE || target == null || !tenantAccess.canAccess(user, target.getId())) {
            throw invalid();
        }
        Instant now = Instant.now();
        user.setLastSignInAt(user.getCurrentSignInAt());
        user.setLastSignInIp(user.getCurrentSignInIp());
        user.setCurrentSignInAt(now);
        user.setCurrentSignInIp(ip);
        user.setSignInCount(user.getSignInCount() + 1);
        users.save(user);
        IssuedRefresh refresh = refreshTokens.issue(user.getId(), target.getId(), null, props.getRefreshTokenTtl(), now, userAgent, ip);
        AuditSupport.asUser(user.getId(), user.getUsername(), target.getKey(), () ->
                audit.record(SERVICE, "User", user.getId(), "LOGIN", auditDetail));
        mail.sendSignIn(target, user, ip);
        return tokens(user, target, refresh);
    }

    @Transactional(noRollbackFor = RefreshTokenReuseException.class)
    public TokenResponse refresh(String rawToken, String ip, String userAgent) {
        Instant now = Instant.now();
        var current = refreshTokens.requireUsable(rawToken, now);
        AppUser user = users.findById(current.getUserId()).orElseThrow(AuthService::invalidRefresh);
        if (user.getStatus() != RecordStatus.ACTIVE) {
            refreshTokens.revokeAllForUser(user.getId(), now);
            throw invalidRefresh();
        }
        Tenant tenant = tenants.findById(current.getTenantId()).orElseThrow(AuthService::invalidRefresh);
        // Locked (directly or through a master) or no longer authorized: the session ends; the next login lands on
        // the home tenant.
        if (!tenantAccess.canAccess(user, tenant.getId())) {
            refreshTokens.revokeFamily(current.getFamilyId(), now);
            throw invalidRefresh();
        }
        IssuedRefresh next = refreshTokens.rotate(current, props.getRefreshTokenTtl(), now, userAgent, ip);
        return tokens(user, tenant, next);
    }

    @Transactional
    public void logout(String rawToken) {
        Instant now = Instant.now();
        refreshTokens.lookup(rawToken).ifPresent(this::auditLogout);
        refreshTokens.revokePresentedFamily(rawToken, now);
    }

    @Transactional
    public void forgotPassword(String email) {
        String normalized = Texts.lower(email);
        if (normalized == null) {
            return;
        }
        users.findByEmail(normalized).filter(user -> user.getStatus() == RecordStatus.ACTIVE).ifPresent(user -> {
            Instant now = Instant.now();
            for (PasswordResetToken previous : resets.findByUserIdAndUsedAtIsNull(user.getId())) {
                previous.setUsedAt(now);
            }
            String raw = TokenHasher.newToken();
            PasswordResetToken token = new PasswordResetToken();
            token.setId(java.util.UUID.randomUUID());
            token.setUserId(user.getId());
            token.setTokenHash(TokenHasher.sha256(raw));
            token.setCreatedAt(now);
            token.setExpiresAt(now.plus(RESET_TTL));
            resets.save(token);
            String link = resetLink(raw);
            String body = "A password reset was requested for your Olympus account.\n\n"
                    + "Reset your password: " + link + "\n\n"
                    + "This link expires in 1 hour. If you did not request it, you can ignore this message.";
            mail.send(user.getTenant(), user.getEmail(), "Reset your Olympus password", body, link);
            String tenantKey = user.getTenant() == null ? null : user.getTenant().getKey();
            AuditSupport.asUser(user.getId(), user.getUsername(), tenantKey, () ->
                    audit.record(SERVICE, "User", user.getId(), "PASSWORD_FORGOT", "reset requested"));
        });
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        PasswordPolicy.check(newPassword);
        PasswordResetToken token = resets.findByTokenHash(TokenHasher.sha256(rawToken))
                .orElseThrow(() -> ApiException.badRequest("Invalid or expired token"));
        Instant now = Instant.now();
        if (token.getUsedAt() != null || token.getExpiresAt() == null || !token.getExpiresAt().isAfter(now)) {
            throw ApiException.badRequest("Invalid or expired token");
        }
        AppUser user = users.findById(token.getUserId()).orElseThrow(() -> ApiException.badRequest("Invalid or expired token"));
        user.setPasswordHash(encoder.encode(newPassword));
        token.setUsedAt(now);
        refreshTokens.revokeAllForUser(user.getId(), now);
        users.save(user);
        String tenantKey = user.getTenant() == null ? null : user.getTenant().getKey();
        AuditSupport.asUser(user.getId(), user.getUsername(), tenantKey, () ->
                audit.record(SERVICE, "User", user.getId(), "PASSWORD_RESET", "password reset"));
    }

    /**
     * New session in {@code tenantId}, which must be accessible to the caller ({@link TenantAccessService}). Root and
     * {@code TENANT_MANAGER} get 404/400 for unknown/blocked tenants; everyone else gets 403 for any tenant outside
     * their accessible set, so the answer does not reveal which tenants exist.
     */
    @Transactional
    public TokenResponse switchTenant(java.util.UUID tenantId, String ip, String userAgent) {
        OlympusPrincipal caller = CurrentUser.get();
        AppUser user = users.findById(caller.userId()).orElseThrow(AuthService::invalidRefresh);
        if (user.getStatus() != RecordStatus.ACTIVE) {
            throw invalidRefresh();
        }
        TenantHierarchy tree = tenantAccess.hierarchy();
        if (!tenantAccess.canAccess(user, tenantId, tree)) {
            if (!TenantAccessService.seesAllTenants(permissions.resolve(user))) {
                throw ApiException.forbidden("Tenant is not authorized for this user");
            }
            if (tree.find(tenantId).isEmpty()) {
                throw ApiException.notFound("Tenant");
            }
            throw ApiException.badRequest("Tenant is not active");
        }
        Tenant target = tree.find(tenantId).orElseThrow();
        Instant now = Instant.now();
        IssuedRefresh refresh = refreshTokens.issue(user.getId(), target.getId(), null, props.getRefreshTokenTtl(), now, userAgent, ip);
        audit.record(SERVICE, "User", user.getId(), "SWITCH_TENANT", "tenant=" + target.getKey());
        return tokens(user, target, refresh);
    }

    /**
     * New session for the caller in their CURRENT home tenant. Used right after a user moved themselves to another
     * tenant (the move revokes their refresh tokens and the access token still names the old tenant).
     */
    @Transactional
    public TokenResponse reissueHomeSession(String ip, String userAgent) {
        OlympusPrincipal caller = CurrentUser.get();
        AppUser user = users.findById(caller.userId()).orElseThrow(AuthService::invalidRefresh);
        Tenant home = user.getTenant();
        if (user.getStatus() != RecordStatus.ACTIVE || home == null || !tenantAccess.canAccess(user, home.getId())) {
            throw invalidRefresh();
        }
        IssuedRefresh refresh = refreshTokens.issue(user.getId(), home.getId(), null, props.getRefreshTokenTtl(), Instant.now(), userAgent, ip);
        audit.record(SERVICE, "User", user.getId(), "SESSION_REISSUE", "tenant=" + home.getKey());
        return tokens(user, home, refresh);
    }

    private TokenResponse tokens(AppUser user, Tenant tenant, IssuedRefresh refresh) {
        var access = permissions.resolve(user);
        ActiveKey key = keys.current();
        String token = jwt.issue(new JwtService.AccessClaims(
                user.getId(),
                user.getUsername(),
                user.getName(),
                user.getEmail(),
                tenant.getKey(),
                tenant.getId(),
                access.root(),
                List.copyOf(access.permissions()),
                Views.activeGroupNames(user),
                Texts.locale(user.getLocale()),
                olympus.getIssuer(),
                Instant.now(),
                props.getAccessTokenTtl()), key.privateKey(), key.kid());
        return new TokenResponse(token, refresh.rawToken(), "Bearer", props.getAccessTokenTtl().toSeconds(), Views.me(user, tenant, access));
    }

    private void auditLogout(RefreshToken token) {
        users.findById(token.getUserId()).ifPresent(user -> {
            String tenantKey = tenants.findById(token.getTenantId()).map(Tenant::getKey).orElse(null);
            AuditSupport.asUser(user.getId(), user.getUsername(), tenantKey, () ->
                    audit.record(SERVICE, "User", user.getId(), "LOGOUT", "session revoked"));
        });
    }

    private String resetLink(String raw) {
        String base = props.getPublicUrl() == null ? "" : props.getPublicUrl().replaceAll("/+$", "");
        return base + "/reset-password?token=" + raw;
    }

    private boolean safeMatches(String raw, String hash) {
        if (hash == null || hash.isBlank()) {
            return false;
        }
        try {
            return encoder.matches(raw, hash);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static ApiException invalid() {
        return ApiException.unauthorized("Invalid credentials");
    }

    private static ApiException invalidRefresh() {
        return ApiException.unauthorized("Invalid refresh token");
    }
}
