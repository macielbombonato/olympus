package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.common.web.ApiException;

class RefreshTokenServiceTest {

    private final MemStore store = new MemStore();
    private final RefreshTokenService service = RefreshTokenService.create(store);
    private final UUID userId = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-06-01T12:00:00Z");
    private final Duration ttl = Duration.ofDays(7);

    @BeforeEach
    void reset() {
        store.clear();
    }

    @Test
    void storesOnlyTheHashAndRotatesInsideTheSameFamily() {
        IssuedRefresh first = service.issue(userId, tenantId, null, ttl, now, "agent", "203.0.113.4");

        assertThat(first.rawToken()).isNotBlank();
        RefreshToken stored = store.findByTokenHash(TokenHasher.sha256(first.rawToken())).orElseThrow();
        assertThat(stored.getTokenHash()).hasSize(64).isNotEqualTo(first.rawToken());
        assertThat(store.hashes()).doesNotContain(first.rawToken());

        IssuedRefresh second = service.rotate(first.rawToken(), ttl, now.plusSeconds(30), "agent-2", "203.0.113.5");

        assertThat(second.rawToken()).isNotEqualTo(first.rawToken());
        assertThat(second.familyId()).isEqualTo(first.familyId());
        assertThat(second.userId()).isEqualTo(userId);
        assertThat(second.tenantId()).isEqualTo(tenantId);
        assertThat(stored.getUsedAt()).isEqualTo(now.plusSeconds(30));
        assertThat(stored.getRevokedAt()).isEqualTo(now.plusSeconds(30));
        assertThat(stored.getReplacedById()).isEqualTo(second.id());
    }

    @Test
    void reuseOfARotatedTokenRevokesTheWholeFamily() {
        IssuedRefresh first = service.issue(userId, tenantId, null, ttl, now, null, null);
        IssuedRefresh second = service.rotate(first.rawToken(), ttl, now.plusSeconds(5), null, null);

        assertThatThrownBy(() -> service.rotate(first.rawToken(), ttl, now.plusSeconds(10), null, null))
                .isInstanceOf(ApiException.class)
                .hasMessage("Invalid refresh token");

        assertThat(store.findByTokenHash(TokenHasher.sha256(second.rawToken())).orElseThrow().getRevokedAt())
                .isEqualTo(now.plusSeconds(10));
    }

    @Test
    void expiredTokenIsRejectedWithoutRevokingTheFamily() {
        IssuedRefresh expired = service.issue(userId, tenantId, null, ttl, now, null, null);
        IssuedRefresh sibling = service.issue(userId, tenantId, expired.familyId(), ttl, now, null, null);
        store.findByTokenHash(TokenHasher.sha256(expired.rawToken())).orElseThrow()
                .setExpiresAt(now.minusSeconds(5));

        assertThatThrownBy(() -> service.rotate(expired.rawToken(), ttl, now, null, null))
                .isInstanceOf(ApiException.class);

        assertThat(store.findByTokenHash(TokenHasher.sha256(sibling.rawToken())).orElseThrow().getRevokedAt()).isNull();
        assertThat(store.findByTokenHash(TokenHasher.sha256(expired.rawToken())).orElseThrow().getUsedAt()).isNull();
    }

    @Test
    void logoutRevokesTheFamilyAndIsIdempotent() {
        IssuedRefresh issued = service.issue(userId, tenantId, null, ttl, now, null, null);
        IssuedRefresh sibling = service.issue(userId, tenantId, issued.familyId(), ttl, now, null, null);

        service.revokePresentedFamily(issued.rawToken(), now.plusSeconds(1));
        service.revokePresentedFamily(issued.rawToken(), now.plusSeconds(2));
        service.revokePresentedFamily("does-not-exist", now);

        assertThat(store.findByTokenHash(TokenHasher.sha256(issued.rawToken())).orElseThrow().getRevokedAt())
                .isEqualTo(now.plusSeconds(1));
        assertThat(store.findByTokenHash(TokenHasher.sha256(sibling.rawToken())).orElseThrow().getRevokedAt())
                .isEqualTo(now.plusSeconds(1));
        assertThatThrownBy(() -> service.rotate(issued.rawToken(), ttl, now.plusSeconds(3), null, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void revokeAllForUserRevokesEverySession() {
        IssuedRefresh one = service.issue(userId, tenantId, null, ttl, now, null, null);
        IssuedRefresh two = service.issue(userId, tenantId, null, ttl, now, null, null);

        service.revokeAllForUser(userId, now.plusSeconds(4));

        assertThat(store.findByTokenHash(TokenHasher.sha256(one.rawToken())).orElseThrow().getRevokedAt()).isNotNull();
        assertThat(store.findByTokenHash(TokenHasher.sha256(two.rawToken())).orElseThrow().getRevokedAt()).isNotNull();
    }

    private static final class MemStore implements RefreshTokenStore {
        private final Map<UUID, RefreshToken> byId = new LinkedHashMap<>();

        void clear() {
            byId.clear();
        }

        List<String> hashes() {
            List<String> hashes = new ArrayList<>();
            for (RefreshToken token : byId.values()) {
                hashes.add(token.getTokenHash());
            }
            return hashes;
        }

        @Override
        public Optional<RefreshToken> findByTokenHash(String tokenHash) {
            return byId.values().stream().filter(token -> tokenHash.equals(token.getTokenHash())).findFirst();
        }

        @Override
        public List<RefreshToken> findByFamilyId(UUID familyId) {
            return byId.values().stream().filter(token -> familyId.equals(token.getFamilyId())).toList();
        }

        @Override
        public List<RefreshToken> findByUserId(UUID userId) {
            return byId.values().stream().filter(token -> userId.equals(token.getUserId())).toList();
        }

        @Override
        public List<RefreshToken> findByTenantId(UUID tenantId) {
            return byId.values().stream().filter(token -> tenantId.equals(token.getTenantId())).toList();
        }

        @Override
        public RefreshToken save(RefreshToken token) {
            byId.put(token.getId(), token);
            return token;
        }
    }
}
