package net.bombonato.olympus.common.security;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Authenticated caller as described by the access token claims.
 */
public record OlympusPrincipal(
        UUID userId,
        String username,
        String name,
        String email,
        String tenantKey,
        UUID tenantId,
        boolean root,
        Set<String> permissions,
        List<String> groups,
        String locale) {

    public boolean has(String permission) {
        return root || permissions.contains(permission);
    }

    public boolean hasAny(String... perms) {
        if (root) {
            return true;
        }
        for (String p : perms) {
            if (permissions.contains(p)) {
                return true;
            }
        }
        return false;
    }
}
