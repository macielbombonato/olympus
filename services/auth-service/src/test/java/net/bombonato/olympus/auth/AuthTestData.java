package net.bombonato.olympus.auth;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.common.security.OlympusPrincipal;

public final class AuthTestData {

    private AuthTestData() {
    }

    public static Tenant tenant(String key, RecordStatus status) {
        Tenant t = new Tenant();
        t.setId(UUID.randomUUID());
        t.setKey(key);
        t.setName(key);
        t.setStatus(status);
        return t;
    }

    public static AppUser user(String username, Tenant tenant) {
        AppUser u = new AppUser();
        u.setId(UUID.randomUUID());
        u.setUsername(username);
        u.setEmail(username + "@example.com");
        u.setName(username);
        u.setTenant(tenant);
        u.setStatus(RecordStatus.ACTIVE);
        u.setLocale("en");
        return u;
    }

    public static PermissionGroup group(String name, String... permissions) {
        PermissionGroup g = new PermissionGroup();
        g.setId(UUID.randomUUID());
        g.setName(name);
        g.setStatus(RecordStatus.ACTIVE);
        g.getPermissions().addAll(List.of(permissions));
        return g;
    }

    public static OlympusPrincipal principal(UUID userId, Tenant tenant, boolean root, String... permissions) {
        return new OlympusPrincipal(userId, "caller", "Caller", "c@example.com", tenant.getKey(), tenant.getId(), root,
                Set.of(permissions), List.of(), "en");
    }

    /** Installs the principal in the SecurityContext so {@code CurrentUser.get()} resolves it. */
    public static OlympusPrincipal signIn(UUID userId, Tenant tenant, boolean root, String... permissions) {
        OlympusPrincipal p = principal(userId, tenant, root, permissions);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(p, null));
        return p;
    }
}
