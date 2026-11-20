package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.auth.repo.RefreshTokenRepository;

class JpaRefreshTokenStoreBehaviourTest {

    @Test
    void delegatesEveryLookupAndSave() {
        RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
        JpaRefreshTokenStore store = new JpaRefreshTokenStore(repository);
        RefreshToken token = new RefreshToken();
        UUID family = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        when(repository.findByTokenHash("hash")).thenReturn(Optional.of(token));
        when(repository.findByFamilyId(family)).thenReturn(List.of(token));
        when(repository.findByUserId(user)).thenReturn(List.of());
        when(repository.findByTenantId(tenant)).thenReturn(List.of(token));
        when(repository.save(token)).thenReturn(token);

        assertThat(store.findByTokenHash("hash")).contains(token);
        assertThat(store.findByFamilyId(family)).containsExactly(token);
        assertThat(store.findByUserId(user)).isEmpty();
        assertThat(store.findByTenantId(tenant)).containsExactly(token);
        assertThat(store.save(token)).isSameAs(token);
        verify(repository).save(token);
    }
}
