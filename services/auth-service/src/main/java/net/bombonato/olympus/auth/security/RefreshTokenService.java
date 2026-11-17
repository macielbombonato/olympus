package net.bombonato.olympus.auth.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.common.web.ApiException;

/**
 * Opaque refresh tokens. Only the SHA-256 hex of the token is stored.
 * Presenting a token that was already used or revoked revokes the whole family.
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final RefreshTokenStore store;
    private final java.util.function.Consumer<Runnable> independent;

    /** Unit tests run revocation inline; there is no surrounding transaction to roll back. */
    public static RefreshTokenService create(RefreshTokenStore store) {
        return new RefreshTokenService(store, Runnable::run);
    }

    @Autowired
    public RefreshTokenService(RefreshTokenStore store, PlatformTransactionManager transactions) {
        this(store, runnable -> {
            TransactionTemplate tx = new TransactionTemplate(transactions);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(status -> runnable.run());
        });
    }

    private RefreshTokenService(RefreshTokenStore store, java.util.function.Consumer<Runnable> independent) {
        this.store = store;
        this.independent = independent;
    }

    @Transactional
    public IssuedRefresh issue(UUID userId, UUID tenantId, UUID familyId, Duration ttl, Instant now,
            String userAgent, String ip) {
        String raw = TokenHasher.newToken();
        RefreshToken token = new RefreshToken();
        token.setId(UUID.randomUUID());
        token.setUserId(userId);
        token.setTenantId(tenantId);
        token.setTokenHash(TokenHasher.sha256(raw));
        token.setFamilyId(familyId == null ? UUID.randomUUID() : familyId);
        token.setExpiresAt(now.plus(ttl));
        token.setCreatedAt(now);
        token.setUserAgent(Texts.limit(userAgent, 512));
        token.setIp(Texts.limit(ip, 64));
        store.save(token);
        return new IssuedRefresh(token.getId(), raw, token.getFamilyId(), userId, tenantId, token.getExpiresAt());
    }

    @Transactional(readOnly = true)
    public Optional<RefreshToken> lookup(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return store.findByTokenHash(TokenHasher.sha256(raw));
    }

    @Transactional
    public RefreshToken requireUsable(String raw, Instant now) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.unauthorized("Invalid refresh token");
        }
        RefreshToken token = store.findByTokenHash(TokenHasher.sha256(raw))
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        if (token.getUsedAt() != null || token.getRevokedAt() != null) {
            reuse(token.getFamilyId(), now);
        }
        if (token.getExpiresAt() == null || !token.getExpiresAt().isAfter(now)) {
            throw ApiException.unauthorized("Invalid refresh token");
        }
        return token;
    }

    @Transactional
    public IssuedRefresh rotate(String raw, Duration ttl, Instant now, String userAgent, String ip) {
        return rotate(requireUsable(raw, now), ttl, now, userAgent, ip);
    }

    @Transactional
    public IssuedRefresh rotate(RefreshToken presented, Duration ttl, Instant now, String userAgent, String ip) {
        RefreshToken current = store.findByTokenHash(presented.getTokenHash())
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        if (current.getUsedAt() != null || current.getRevokedAt() != null) {
            reuse(current.getFamilyId(), now);
        }
        IssuedRefresh next = issue(current.getUserId(), current.getTenantId(), current.getFamilyId(), ttl, now, userAgent, ip);
        current.setUsedAt(now);
        current.setRevokedAt(now);
        current.setReplacedById(next.id());
        store.save(current);
        return next;
    }

    /** Logout. Unknown tokens are ignored. */
    @Transactional
    public void revokePresentedFamily(String raw, Instant now) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        store.findByTokenHash(TokenHasher.sha256(raw)).ifPresent(token -> revokeFamily(token.getFamilyId(), now));
    }

    @Transactional
    public void revokeFamily(UUID familyId, Instant now) {
        for (RefreshToken token : store.findByFamilyId(familyId)) {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(now);
                store.save(token);
            }
        }
    }

    @Transactional
    public void revokeAllForUser(UUID userId, Instant now) {
        for (RefreshToken token : store.findByUserId(userId)) {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(now);
                store.save(token);
            }
        }
    }

    @Transactional
    public void revokeAllForTenant(UUID tenantId, Instant now) {
        for (RefreshToken token : store.findByTenantId(tenantId)) {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(now);
                store.save(token);
            }
        }
    }

    private void reuse(UUID familyId, Instant now) {
        log.warn("Refresh token reuse detected for family {}", familyId);
        // Commit even if the caller's transaction rolls back on the 401.
        independent.accept(() -> revokeFamily(familyId, now));
        throw ApiException.unauthorized("Invalid refresh token");
    }
}
