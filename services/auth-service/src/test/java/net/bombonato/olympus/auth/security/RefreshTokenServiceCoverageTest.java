package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.common.web.ApiException;

class RefreshTokenServiceCoverageTest {

    private final RefreshTokenStore store = mock(RefreshTokenStore.class);
    private final RefreshTokenService service = new RefreshTokenService(store);
    private final Instant now = Instant.parse("2026-06-01T12:00:00Z");

    @Test
    void rejectsBlankAndUnknownTokensAndRevokesAReusedFamily() {
        assertThat(service.lookup(null)).isEmpty();
        assertThat(service.lookup("  ")).isEmpty();
        assertThatThrownBy(() -> service.requireUsable(null, now)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.requireUsable("  ", now)).isInstanceOf(ApiException.class);
        when(store.findByTokenHash(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.requireUsable("missing", now)).isInstanceOf(ApiException.class);
        assertThat(service.lookup("missing")).isEmpty();

        service.revokePresentedFamily(null, now);
        service.revokePresentedFamily(" ", now);
        verify(store, never()).findByFamilyId(any());

        RefreshToken used = token();
        used.setTokenHash(TokenHasher.sha256("presented"));
        used.setUsedAt(now.minusSeconds(5));
        RefreshToken sibling = token();
        sibling.setFamilyId(used.getFamilyId());
        sibling.setRevokedAt(now.minusSeconds(1));
        when(store.findByTokenHash(used.getTokenHash())).thenReturn(Optional.of(used));
        when(store.findByFamilyId(used.getFamilyId())).thenReturn(List.of(used, sibling));
        assertThatThrownBy(() -> service.requireUsable("presented", now)).isInstanceOf(RefreshTokenReuseException.class);
        assertThat(used.getRevokedAt()).isEqualTo(now);
        assertThat(sibling.getRevokedAt()).isEqualTo(now.minusSeconds(1));

        RefreshToken gone = token();
        when(store.findByTokenHash(gone.getTokenHash())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.rotate(gone, Duration.ofDays(1), now, "ua", "ip")).isInstanceOf(ApiException.class);
    }

    @Test
    void issueTruncatesClientMetadataAndRevokesEveryTenantSession() {
        when(store.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        IssuedRefresh issued = service.issue(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Duration.ofHours(1), now,
                "a".repeat(600), "i".repeat(80));
        assertThat(issued.rawToken()).isNotBlank();
        org.mockito.ArgumentCaptor<RefreshToken> saved = org.mockito.ArgumentCaptor.forClass(RefreshToken.class);
        verify(store).save(saved.capture());
        assertThat(saved.getValue().getUserAgent()).hasSize(512);
        assertThat(saved.getValue().getIp()).hasSize(64);
        assertThat(saved.getValue().getFamilyId()).isEqualTo(issued.familyId());

        UUID tenantId = UUID.randomUUID();
        RefreshToken open = token();
        RefreshToken closed = token();
        closed.setRevokedAt(now.minusSeconds(3));
        when(store.findByTenantId(tenantId)).thenReturn(List.of(open, closed));
        service.revokeAllForTenant(tenantId, now);
        assertThat(open.getRevokedAt()).isEqualTo(now);
        assertThat(closed.getRevokedAt()).isEqualTo(now.minusSeconds(3));
    }

    private static RefreshToken token() {
        RefreshToken token = new RefreshToken();
        token.setId(UUID.randomUUID());
        token.setTokenHash(UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""));
        token.setFamilyId(UUID.randomUUID());
        token.setUserId(UUID.randomUUID());
        token.setTenantId(UUID.randomUUID());
        token.setExpiresAt(Instant.parse("2026-07-01T00:00:00Z"));
        return token;
    }
}
