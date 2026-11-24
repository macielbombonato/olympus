package net.bombonato.olympus.auth.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserResponse(
        UUID id,
        String username,
        String name,
        String email,
        String mobile,
        String locale,
        String status,
        boolean systemUser,
        boolean root,
        UUID tenantId,
        String tenantKey,
        String tenantName,
        List<UUID> groupIds,
        List<GroupRef> groups,
        List<String> permissions,
        List<String> effectivePermissions,
        UUID avatarFileId,
        long signInCount,
        Instant currentSignInAt,
        String currentSignInIp,
        Instant lastSignInAt,
        String lastSignInIp,
        Instant createdAt,
        Instant updatedAt,
        /** Directly authorized tenants (home included), by name. Descendants of each one are inherited. */
        List<UUID> tenantIds,
        List<TenantRef> tenants) {
}
