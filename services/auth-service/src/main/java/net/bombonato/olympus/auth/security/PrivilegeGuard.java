package net.bombonato.olympus.auth.security;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

/**
 * A non-root caller may only grant permissions they already hold, and may not add anyone to a root group.
 * Permissions the target already has are not treated as new grants.
 */
public final class PrivilegeGuard {

    public void assertMayGrant(OlympusPrincipal caller, Collection<String> granted, Collection<String> alreadyHeld,
            boolean assigningRootGroup) {
        if (caller.root()) {
            return;
        }
        if (assigningRootGroup) {
            throw ApiException.forbidden("Cannot assign a root group");
        }
        Set<String> owned = caller.permissions() == null ? Set.of() : caller.permissions();
        Set<String> previous = alreadyHeld == null ? Set.of() : new HashSet<>(alreadyHeld);
        if (granted == null) {
            return;
        }
        for (String permission : granted) {
            if (permission == null || permission.isBlank() || previous.contains(permission)) {
                continue;
            }
            if (!owned.contains(permission)) {
                throw ApiException.forbidden("Cannot grant permission " + permission);
            }
        }
    }
}
