package net.bombonato.olympus.sdk.testing;

import java.util.UUID;
import java.util.function.Supplier;

import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.tenant.TenantContext;

/** Opens and restores a {@link TenantContext} for service/JPA unit and tenant-isolation tests. */
public final class TenantTestSupport {

    private TenantTestSupport() {
    }

    public static void asUser(OlympusPrincipal principal, Runnable body) {
        TenantContext.runAs(principal, body);
    }

    public static <T> T callAsUser(OlympusPrincipal principal, Supplier<T> body) {
        return TenantContext.callAs(principal, body);
    }

    public static void asUser(PrincipalClaims claims, Runnable body) {
        TenantContext.runAs(claims.toPrincipal(), body);
    }

    public static <T> T callAsUser(PrincipalClaims claims, Supplier<T> body) {
        return TenantContext.callAs(claims.toPrincipal(), body);
    }

    public static void asTenant(UUID tenantId, Runnable body) {
        TenantContext.runAs(tenantId, body);
    }

    public static <T> T callAsTenant(UUID tenantId, Supplier<T> body) {
        return TenantContext.callAs(tenantId, body);
    }
}
