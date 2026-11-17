package net.bombonato.olympus.auth.security;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.auth.repo.RefreshTokenRepository;

@Component
public class JpaRefreshTokenStore implements RefreshTokenStore {

    private final RefreshTokenRepository repository;

    public JpaRefreshTokenStore(RefreshTokenRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<RefreshToken> findByTokenHash(String tokenHash) {
        return repository.findByTokenHash(tokenHash);
    }

    @Override
    public List<RefreshToken> findByFamilyId(UUID familyId) {
        return repository.findByFamilyId(familyId);
    }

    @Override
    public List<RefreshToken> findByUserId(UUID userId) {
        return repository.findByUserId(userId);
    }

    @Override
    public List<RefreshToken> findByTenantId(UUID tenantId) {
        return repository.findByTenantId(tenantId);
    }

    @Override
    public RefreshToken save(RefreshToken token) {
        return repository.save(token);
    }
}
