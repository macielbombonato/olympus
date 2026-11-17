package net.bombonato.olympus.common.security;

import java.util.UUID;

/**
 * SpEL helper registered as bean {@code perm}: {@code @PreAuthorize("@perm.has('USER_LIST')")}.
 * Root callers (rootuser / members of a root group) always pass.
 */
public class PermissionChecker {

    public boolean has(String permission) {
        return CurrentUser.find().map(p -> p.has(permission)).orElse(false);
    }

    public boolean any(String... permissions) {
        return CurrentUser.find().map(p -> p.hasAny(permissions)).orElse(false);
    }

    public boolean root() {
        return CurrentUser.find().map(OlympusPrincipal::root).orElse(false);
    }

    public boolean self(UUID userId) {
        return CurrentUser.find().map(p -> p.userId().equals(userId)).orElse(false);
    }

    public boolean selfOr(UUID userId, String permission) {
        return self(userId) || has(permission);
    }
}
