package net.bombonato.olympus.sdk.backup;

import java.util.List;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.security.OlympusClaims;

/**
 * Checks the short-lived service token core-service presents to a module's backup endpoints. The SDK already
 * validated signature, issuer, expiry and the {@code olympus} audience; this adds the backup-specific claims:
 * {@code svc = olympus-backup}, the exact {@code scope} and the audience {@code module:<key>}.
 *
 * <p>The token carries no permission and no root flag, so {@code @RequiresPermission} cannot guard these endpoints:
 * annotate them with {@code @PreAuthorize("isAuthenticated()")} and call {@link #require} first.
 */
public final class BackupServiceToken {

    public static final String SERVICE = "olympus-backup";
    public static final String SCOPE_EXPORT = "backup:export";
    public static final String SCOPE_IMPORT = "backup:import";

    private BackupServiceToken() {
    }

    /** Audience the platform binds the token to: {@code module:<moduleKey>}. */
    public static String audience(String moduleKey) {
        return "module:" + moduleKey;
    }

    /** True for any platform service token ({@code svc} claim present); user tokens never carry it. */
    public static boolean isServiceToken(Jwt jwt) {
        return jwt != null && jwt.getClaimAsString(OlympusClaims.SERVICE) != null;
    }

    /** Throws {@link AccessDeniedException} (403) unless {@code jwt} is the backup token of this module for {@code scope}. */
    public static void require(Jwt jwt, ModuleManifest manifest, String scope) {
        if (!matches(jwt, manifest.key(), scope)) {
            throw new AccessDeniedException("A platform backup service token is required");
        }
    }

    static boolean matches(Jwt jwt, String moduleKey, String scope) {
        if (jwt == null || scope == null) {
            return false;
        }
        List<String> audience = jwt.getAudience();
        return SERVICE.equals(jwt.getClaimAsString(OlympusClaims.SERVICE))
                && scope.equals(jwt.getClaimAsString(OlympusClaims.SCOPE))
                && audience != null && audience.contains(audience(moduleKey));
    }
}
