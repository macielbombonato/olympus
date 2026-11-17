package net.bombonato.olympus.auth.security;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.bombonato.olympus.auth.domain.RefreshToken;

public interface RefreshTokenStore {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    List<RefreshToken> findByFamilyId(UUID familyId);

    List<RefreshToken> findByUserId(UUID userId);

    List<RefreshToken> findByTenantId(UUID tenantId);

    RefreshToken save(RefreshToken token);
}
