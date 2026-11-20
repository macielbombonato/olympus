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
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.SigningKey;
import net.bombonato.olympus.auth.repo.SigningKeyRepository;

class SigningKeyProviderTest {

    private static final ActiveKey KEY = PemKeys.generate(2048);

    private final SigningKeyRepository repository = mock(SigningKeyRepository.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final AuthProperties props = new AuthProperties();

    private SigningKeyProvider provider() {
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        SigningKeyProvider p = new SigningKeyProvider(props, repository, new JwtService(), transactions);
        p.preloadEnvKey();
        return p;
    }

    @Test
    void environmentKeyWinsAndNeverTouchesTheDatabase() {
        props.setJwtPrivateKey(PemKeys.toPrivatePem(KEY.privateKey()));
        SigningKeyProvider p = provider();

        p.warmUp();

        assertThat(p.current().kid()).isEqualTo(KEY.kid());
        assertThat(p.findPublic(KEY.kid())).contains(KEY.publicKey());
        assertThat(p.findPublic("other")).isEmpty();
        assertThat(p.findPublic(null)).isEmpty();
        assertThat(p.findPublic(" ")).isEmpty();
        verify(repository, never()).findByActiveTrueOrderByCreatedAtDesc();
    }

    @Test
    void firstBootGeneratesAndPersistsInANewTransactionOnce() {
        when(repository.findByActiveTrueOrderByCreatedAtDesc()).thenReturn(List.of());
        SigningKeyProvider p = provider();

        String kid = p.current().kid();
        p.current();

        ArgumentCaptor<SigningKey> row = ArgumentCaptor.forClass(SigningKey.class);
        verify(repository).save(row.capture());
        verify(repository, times(1)).findByActiveTrueOrderByCreatedAtDesc();
        verify(transactions).commit(any());
        assertThat(row.getValue().getKid()).isEqualTo(kid);
        assertThat(row.getValue().isActive()).isTrue();
        assertThat(row.getValue().getPrivatePem()).startsWith("-----BEGIN PRIVATE KEY-----");
    }

    @Test
    void storedKeysAreLoadedAndPublishedAsJwks() {
        SigningKey row = new SigningKey();
        row.setKid(KEY.kid());
        row.setPublicPem(PemKeys.toPublicPem(KEY.publicKey()));
        row.setPrivatePem(PemKeys.toPrivatePem(KEY.privateKey()));
        row.setCreatedAt(Instant.now());
        row.setActive(true);
        when(repository.findByActiveTrueOrderByCreatedAtDesc()).thenReturn(List.of(row));
        SigningKeyProvider p = provider();

        Map<String, Object> jwks = p.jwks();

        assertThat(p.current().kid()).isEqualTo(KEY.kid());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) jwks.get("keys");
        assertThat(keys).singleElement().satisfies(k -> assertThat(k.get("kid")).isEqualTo(KEY.kid()));
        verify(repository, never()).save(any());
    }

    @Test
    void invalidEnvironmentKeyFailsFast() {
        props.setJwtPrivateKey("not a pem");
        assertThatThrownBy(this::provider).isInstanceOf(RuntimeException.class);
    }
}
