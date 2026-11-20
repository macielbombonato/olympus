package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.SigningKey;
import net.bombonato.olympus.auth.repo.SigningKeyRepository;

class SigningKeyProviderBehaviourTest {

    @Test
    void generatesOnceThenServesTheCachedKeyAndJwks() {
        SigningKeyRepository repository = mock(SigningKeyRepository.class);
        when(repository.findByActiveTrueOrderByCreatedAtDesc()).thenReturn(List.of());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        SigningKeyProvider provider = provider(new AuthProperties(), repository);

        ActiveKey first = provider.current();
        ActiveKey second = provider.current();
        provider.warmUp();

        assertThat(second.kid()).isEqualTo(first.kid());
        assertThat(first.publicKey().getModulus()).isEqualTo(second.publicKey().getModulus());
        verify(repository, times(1)).save(any(SigningKey.class));
        assertThat(provider.findPublic(first.kid())).contains(first.publicKey());
        assertThat(provider.findPublic("missing")).isEmpty();
        assertThat(provider.findPublic(" ")).isEmpty();
        assertThat(provider.findPublic(null)).isEmpty();
        assertThat(provider.jwks().get("keys")).isInstanceOf(List.class);
    }

    @Test
    void prefersTheConfiguredPemAndCanReadAStoredRow() throws Exception {
        ActiveKey generated = PemKeys.generate(2048);
        AuthProperties props = new AuthProperties();
        props.setJwtPrivateKey(PemKeys.toPrivatePem(generated.privateKey()).replace("\n", "\\n"));
        SigningKeyRepository repository = mock(SigningKeyRepository.class);
        SigningKeyProvider fromEnv = provider(props, repository);
        fromEnv.preloadEnvKey();
        assertThat(fromEnv.current().kid()).isEqualTo(generated.kid());
        fromEnv.warmUp();
        verify(repository, never()).findByActiveTrueOrderByCreatedAtDesc();

        SigningKey matching = row(generated.kid(), generated);
        SigningKey renamed = row("stored-kid", generated);
        SigningKeyRepository stored = mock(SigningKeyRepository.class);
        when(stored.findByActiveTrueOrderByCreatedAtDesc()).thenReturn(List.of(renamed, matching));
        SigningKeyProvider fromDb = provider(new AuthProperties(), stored);
        ActiveKey current = fromDb.current();
        assertThat(current.kid()).isEqualTo("stored-kid");
        assertThat(current.publicKey().getModulus()).isEqualTo(generated.publicKey().getModulus());
        assertThat(fromDb.findPublic(generated.kid())).isPresent();
        assertThat(fromDb.findPublic("stored-kid")).contains(current.publicKey());

        var cached = SigningKeyProvider.class.getDeclaredField("cached");
        cached.setAccessible(true);
        cached.set(fromDb, List.of());
        assertThatThrownBy(fromDb::current).isInstanceOf(IllegalStateException.class).hasMessageContaining("No signing key");
    }

    private static SigningKeyProvider provider(AuthProperties props, SigningKeyRepository repository) {
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new SigningKeyProvider(props, repository, new JwtService(), transactions);
    }

    private static SigningKey row(String kid, ActiveKey key) {
        SigningKey row = new SigningKey();
        row.setKid(kid);
        row.setPrivatePem(PemKeys.toPrivatePem(key.privateKey()));
        row.setPublicPem(PemKeys.toPublicPem(key.publicKey()));
        row.setCreatedAt(Instant.parse("2024-01-01T00:00:00Z"));
        row.setActive(true);
        return row;
    }
}
