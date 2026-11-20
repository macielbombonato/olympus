package net.bombonato.olympus.sdk.tenant;

import net.bombonato.olympus.sdk.security.OlympusPrincipal;

/** Opens/clears a request scope the way {@link TenantContextFilter} does, for tests in other packages. */
public final class TenantTestSupport {

    private TenantTestSupport() {
    }

    public static void asUser(OlympusPrincipal principal, Runnable body) {
        TenantContext.open(principal);
        try {
            body.run();
        } finally {
            TenantContext.clear();
        }
    }
}
