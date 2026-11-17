package net.bombonato.olympus.core.audit;

import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.OlympusPrincipal;

/**
 * Non-root callers see only their own tenant unless they hold {@code USER_VIEW_ALL_DATA}.
 * {@code matchNone} means the requested tenant can never intersect the caller's scope.
 */
public record AuditVisibility(boolean matchNone, String tenantFilter) {

    public static AuditVisibility of(OlympusPrincipal user, String requestedTenant) {
        boolean all = user.root() || user.has(CorePermission.USER_VIEW_ALL_DATA.name());
        String requested = requestedTenant == null ? "" : requestedTenant.trim();
        if (all) {
            return new AuditVisibility(false, requested);
        }
        if (!requested.isEmpty() && !requested.equals(user.tenantKey())) {
            return new AuditVisibility(true, "");
        }
        return new AuditVisibility(false, user.tenantKey() == null ? "" : user.tenantKey());
    }
}
