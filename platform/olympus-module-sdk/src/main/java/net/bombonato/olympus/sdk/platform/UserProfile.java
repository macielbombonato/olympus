package net.bombonato.olympus.sdk.platform;

import java.util.List;
import java.util.UUID;

/** The caller's profile as known by auth-service ({@code GET /me}). */
public record UserProfile(
        UUID id,
        String username,
        String name,
        String email,
        String locale,
        UUID avatarFileId,
        boolean root,
        List<String> permissions,
        List<String> groups,
        TenantInfo tenant) {
}
