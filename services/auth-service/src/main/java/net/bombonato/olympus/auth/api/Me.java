package net.bombonato.olympus.auth.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Me(
        UUID id,
        String username,
        String name,
        String email,
        String mobile,
        String locale,
        UUID avatarFileId,
        boolean root,
        List<String> permissions,
        List<GroupRef> groups,
        MeTenant tenant,
        long signInCount,
        Instant lastSignInAt,
        String lastSignInIp) {
}
