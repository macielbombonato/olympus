package net.bombonato.olympus.auth.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.api.AccessibleTenant;
import net.bombonato.olympus.auth.api.Me;
import net.bombonato.olympus.auth.api.UpdateMeRequest;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PasswordPolicy;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

@Service
public class MeService {

    private static final String SERVICE = "auth-service";

    private final UserRepository users;
    private final TenantRepository tenants;
    private final UserService userService;
    private final PasswordEncoder encoder;
    private final PermissionResolver permissions;
    private final RefreshTokenService refreshTokens;
    private final AuditPublisher audit;
    private final TenantAccessService tenantAccess;

    public MeService(UserRepository users, TenantRepository tenants, UserService userService, PasswordEncoder encoder,
            PermissionResolver permissions, RefreshTokenService refreshTokens, AuditPublisher audit,
            TenantAccessService tenantAccess) {
        this.users = users;
        this.tenants = tenants;
        this.userService = userService;
        this.encoder = encoder;
        this.permissions = permissions;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
        this.tenantAccess = tenantAccess;
    }

    /**
     * The caller's profile in the session tenant. A session tenant that is no longer accessible (authorization revoked
     * or tenant blocked, directly or through its master) answers 401, so clients and modules ({@code PlatformClient})
     * stop using the still-valid access token right away instead of waiting for it to expire.
     */
    @Transactional(readOnly = true)
    public Me current() {
        AppUser user = requireSelf();
        Tenant tenant = sessionTenant();
        if (!tenantAccess.canAccess(user, tenant.getId())) {
            throw ApiException.unauthorized("Tenant access revoked");
        }
        return toMe(user, tenant);
    }

    /** Tenants the caller may switch to, in tree order (header switcher). */
    @Transactional(readOnly = true)
    public List<AccessibleTenant> tenants() {
        AppUser user = requireSelf();
        UUID home = user.getTenant() == null ? null : user.getTenant().getId();
        UUID current = CurrentUser.get().tenantId();
        return tenantAccess.accessible(user).stream()
                .map(node -> Views.accessibleTenant(node, home, current))
                .toList();
    }

    @Transactional
    public Me update(UpdateMeRequest request) {
        OlympusPrincipal caller = CurrentUser.get();
        AppUser user = requireSelf();
        String email = Texts.lower(request.email());
        if (email == null) {
            throw ApiException.badRequest("Email is required");
        }
        if (users.existsByEmailAndIdNot(email, user.getId())) {
            throw ApiException.conflict("Email already exists");
        }
        String locale = Texts.locale(request.locale());
        if (locale.length() > 16) {
            throw ApiException.badRequest("Locale is too long");
        }
        // Reject a forbidden move before any profile field is written. Groups are not part of this request.
        userService.moveHomeTenant(caller, user, request.tenantId());
        user.setName(request.name().trim());
        user.setEmail(email);
        user.setMobile(Texts.trimToNull(request.mobile()));
        user.setLocale(locale);
        user.setAvatarFileId(request.avatarFileId());
        user.setUpdatedBy(caller.username());
        audit.record(SERVICE, "User", user.getId(), "UPDATE", "profile");
        return toMe(user, sessionTenant());
    }

    @Transactional
    public void changePassword(String currentPassword, String newPassword) {
        AppUser user = requireSelf();
        if (!encoder.matches(currentPassword, user.getPasswordHash())) {
            throw ApiException.badRequest("Current password is incorrect");
        }
        PasswordPolicy.check(newPassword);
        user.setPasswordHash(encoder.encode(newPassword));
        user.setUpdatedBy(user.getUsername());
        refreshTokens.revokeAllForUser(user.getId(), Instant.now());
        audit.record(SERVICE, "User", user.getId(), "PASSWORD_CHANGE", "password changed");
    }

    private AppUser requireSelf() {
        return users.findById(CurrentUser.get().userId()).orElseThrow(() -> ApiException.notFound("User"));
    }

    private Tenant sessionTenant() {
        OlympusPrincipal caller = CurrentUser.get();
        if (caller.tenantId() == null) {
            throw ApiException.notFound("Tenant");
        }
        return tenants.findById(caller.tenantId()).orElseThrow(() -> ApiException.notFound("Tenant"));
    }

    private Me toMe(AppUser user, Tenant tenant) {
        return Views.me(user, tenant, permissions.resolve(user));
    }
}
