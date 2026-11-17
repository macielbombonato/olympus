package net.bombonato.olympus.auth.security;

import java.time.Instant;
import java.util.UUID;

public record IssuedRefresh(UUID id, String rawToken, UUID familyId, UUID userId, UUID tenantId, Instant expiresAt) {
}
