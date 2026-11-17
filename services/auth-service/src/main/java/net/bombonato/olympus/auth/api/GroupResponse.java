package net.bombonato.olympus.auth.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record GroupResponse(
        UUID id,
        String name,
        String description,
        String status,
        boolean root,
        boolean systemGroup,
        List<String> permissions,
        long memberCount,
        Instant createdAt,
        Instant updatedAt) {
}
