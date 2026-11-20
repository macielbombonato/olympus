package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.auth.repo.RefreshTokenRepository;

/** Exercises the service through {@link JpaRefreshTokenStore} backed by an in-memory repository. */
class RefreshTokenEdgeCasesTest {

    private final List<RefreshToken> rows = new ArrayList<>();
    private final RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
    private final RefreshTokenService service = RefreshTokenService.create(new JpaRefreshTokenStore(repository));
    private final UUID userId = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-06-01T12:00:00Z");
    private final Duration ttl = Duration.ofDays(1);

    @BeforeEach
    void setUp() {
        when(repository.save(any())).thenAnswer(inv -> {
            RefreshToken t = inv.getArgument(0);
            rows.removeIf(r -> r.getId().equals(t.getId()));
            rows.add(t);
            return t;
        });
        when(repository.findByTokenHash(any())).thenAnswer(inv -> rows.stream()
                .filter(r -> r.getTokenHash().equals(inv.getArgument(0))).findFirst());
        when(repository.findByFamilyId(any())).thenAnswer(inv -> rows.stream()
                .filter(r -> r.getFamilyId().equals(inv.getArgument(0))).toList());
        when(repository.findByUserId(any())).thenAnswer(inv -> rows.stream()
                .filter(r -> r.getUserId().equals(inv.getArgument(0))).toList());
        when(repository.findByTenantId(any())).thenAnswer(inv -> rows.stream()
                .filter(r -> r.getTenantId().equals(inv.getArgument(0))).toList());
    }

    @Test
    void blankAndUnknownTokens() {
        assertThat(service.lookup(null)).isEmpty();
        assertThat(service.lookup(" ")).isEmpty();
        assertThat(service.lookup("unknown")).isEmpty();
        assertThatThrownBy(() -> service.requireUsable(null, now)).hasMessageContaining("Invalid refresh token");
        assertThatThrownBy(() -> service.requireUsable(" ", now)).hasMessageContaining("Invalid refresh token");
        assertThatThrownBy(() -> service.requireUsable("unknown", now)).hasMessageContaining("Invalid refresh token");
        service.revokePresentedFamily(null, now);
        service.revokePresentedFamily(" ", now);
        service.revokePresentedFamily("unknown", now);
        assertThat(rows).isEmpty();
    }

    @Test
    void expiredTokenIsRejectedWithoutRevokingTheFamily() {
        IssuedRefresh issued = service.issue(userId, tenantId, null, ttl, now, null, null);
        assertThat(service.lookup(issued.rawToken())).isPresent();

        assertThatThrownBy(() -> service.requireUsable(issued.rawToken(), now.plus(ttl)))
                .hasMessageContaining("Invalid refresh token");
        assertThat(rows.get(0).getRevokedAt()).isNull();

        rows.get(0).setExpiresAt(null);
        assertThatThrownBy(() -> service.requireUsable(issued.rawToken(), now)).hasMessageContaining("Invalid");
    }

    @Test
    void rotatingAStaleEntityDetectsReuse() {
        IssuedRefresh issued = service.issue(userId, tenantId, null, ttl, now, null, null);
        RefreshToken presented = service.requireUsable(issued.rawToken(), now);
        rows.get(0).setRevokedAt(now);

        assertThatThrownBy(() -> service.rotate(presented, ttl, now, null, null)).isInstanceOf(RuntimeException.class);

        RefreshToken ghost = new RefreshToken();
        ghost.setTokenHash("missing");
        assertThatThrownBy(() -> service.rotate(ghost, ttl, now, null, null)).hasMessageContaining("Invalid refresh token");
    }

    @Test
    void revokeAllForTenantSkipsAlreadyRevokedTokens() {
        service.issue(userId, tenantId, null, ttl, now, null, null);
        service.issue(UUID.randomUUID(), tenantId, null, ttl, now, null, null);
        service.issue(userId, UUID.randomUUID(), null, ttl, now, null, null);
        rows.get(0).setRevokedAt(now.minusSeconds(60));

        service.revokeAllForTenant(tenantId, now);
        service.revokeAllForUser(userId, now.plusSeconds(1));

        assertThat(rows.get(0).getRevokedAt()).isEqualTo(now.minusSeconds(60));
        assertThat(rows.get(1).getRevokedAt()).isEqualTo(now);
        assertThat(rows.get(2).getRevokedAt()).isEqualTo(now.plusSeconds(1));
    }
}
