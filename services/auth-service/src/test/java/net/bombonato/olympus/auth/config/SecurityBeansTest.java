package net.bombonato.olympus.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import net.bombonato.olympus.auth.security.ActiveKey;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.PemKeys;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.common.config.OlympusProperties;

class SecurityBeansTest {

    private static final ActiveKey KEY = PemKeys.generate(2048);
    private final SecurityBeans beans = new SecurityBeans();
    private final JwtService jwt = beans.jwtService();

    private String token(String issuer, String kid) {
        return jwt.issue(new JwtService.AccessClaims(UUID.randomUUID(), "ada", "Ada", "ada@x.io", "default",
                UUID.randomUUID(), false, List.of("USER_LIST"), List.of(), null, issuer, Instant.now(),
                Duration.ofMinutes(5)), KEY.privateKey(), kid);
    }

    @Test
    void simpleBeans() {
        assertThat(beans.passwordEncoder().matches("x", beans.passwordEncoder().encode("x"))).isTrue();
        assertThat(beans.permissionResolver()).isNotNull();
        assertThat(beans.privilegeGuard()).isNotNull();
        AuthProperties props = new AuthProperties();
        props.setEncryptionKey(AuthProperties.DEV_ENCRYPTION_KEY);
        StartupGuard guard = new StartupGuard(props, new OlympusProperties(), new MockEnvironment());
        assertThat(beans.cryptoService(props, guard).decrypt(beans.cryptoService(props, guard).encrypt("hi")))
                .isEqualTo("hi");
    }

    @Test
    void decoderUsesLocalKeysAndCachesPerKid() {
        SigningKeyProvider keys = mock(SigningKeyProvider.class);
        when(keys.findPublic(KEY.kid())).thenReturn(Optional.of(KEY.publicKey()));
        when(keys.findPublic("unknown")).thenReturn(Optional.empty());
        JwtDecoder decoder = beans.jwtDecoder(keys, new OlympusProperties());

        assertThat(decoder.decode(token("olympus", KEY.kid())).getSubject()).isNotBlank();
        decoder.decode(token("olympus", KEY.kid()));
        verify(keys, times(1)).findPublic(KEY.kid());

        assertThatThrownBy(() -> decoder.decode(token("evil", KEY.kid()))).isInstanceOf(JwtValidationException.class);
        assertThatThrownBy(() -> decoder.decode(token("olympus", "unknown"))).hasMessageContaining("Unknown signing key");
        assertThatThrownBy(() -> decoder.decode(token("olympus", null))).hasMessageContaining("Missing kid");
        assertThatThrownBy(() -> decoder.decode(token("olympus", " "))).hasMessageContaining("Missing kid");
        assertThatThrownBy(() -> decoder.decode("not-a-jwt")).isInstanceOf(BadJwtException.class)
                .hasMessageContaining("Malformed");
    }
}
