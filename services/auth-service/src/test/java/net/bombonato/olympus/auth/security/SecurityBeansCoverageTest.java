package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.config.LoginSecurityProperties;
import net.bombonato.olympus.auth.config.SecurityBeans;
import net.bombonato.olympus.auth.config.StartupGuard;
import net.bombonato.olympus.common.config.OlympusProperties;

class SecurityBeansCoverageTest {

    @Test
    void exposesTheLocalSecurityCollaborators() {
        SecurityBeans beans = new SecurityBeans();
        assertThat(beans.passwordEncoder().encode("password1")).isNotBlank();
        assertThat(beans.jwtService()).isInstanceOf(JwtService.class);
        assertThat(beans.permissionResolver().resolve(false, List.of(), List.of()).permissions()).isEmpty();
        assertThat(beans.privilegeGuard()).isInstanceOf(PrivilegeGuard.class);

        LoginSecurityProperties login = new LoginSecurityProperties();
        login.setMaxAttempts(1);
        login.setWindow(Duration.ofMinutes(1));
        login.setMaxKeys(4);
        LoginAttemptLimiter limiter = beans.loginAttemptLimiter(login);
        limiter.recordFailure("ada", "127.0.0.1");
        assertThatThrownBy(() -> limiter.checkAllowed("ada", "127.0.0.1")).isInstanceOf(LoginRateLimitedException.class);

        AuthProperties props = new AuthProperties();
        assertThatThrownBy(() -> beans.cryptoService(props, null)).isInstanceOf(NullPointerException.class);
        CryptoService crypto = beans.cryptoService(props, mock(StartupGuard.class));
        assertThat(crypto.decrypt(crypto.encrypt("ok"))).isEqualTo("ok");
    }

    @Test
    void jwtDecoderUsesTheLocalKeyCacheAndRejectsBadTokens() throws Exception {
        ActiveKey key = PemKeys.generate(2048);
        SigningKeyProvider keys = mock(SigningKeyProvider.class);
        when(keys.findPublic(key.kid())).thenReturn(Optional.of(key.publicKey()));
        when(keys.findPublic("missing")).thenReturn(Optional.empty());
        OlympusProperties olympus = new OlympusProperties();
        var decoder = new SecurityBeans().jwtDecoder(keys, olympus);

        UUID userId = UUID.randomUUID();
        String token = new JwtService().issue(new JwtService.AccessClaims(userId, "ada", "Ada", "ada@example.com", "default",
                UUID.randomUUID(), false, null, java.util.Arrays.asList(" ", null), null, "olympus", Instant.now(), Duration.ofMinutes(5)),
                key.privateKey(), key.kid());
        Jwt first = decoder.decode(token);
        Jwt second = decoder.decode(token);
        assertThat(first.getSubject()).isEqualTo(userId.toString());
        assertThat(second.getClaimAsString("locale")).isEqualTo("en");

        assertThatThrownBy(() -> decoder.decode("not-a-jwt")).isInstanceOf(BadJwtException.class).hasMessageContaining("Malformed");
        assertThatThrownBy(() -> decoder.decode(signed(key, " "))).isInstanceOf(BadJwtException.class).hasMessageContaining("kid");
        assertThatThrownBy(() -> decoder.decode(signed(key, null))).isInstanceOf(BadJwtException.class).hasMessageContaining("kid");
        assertThatThrownBy(() -> decoder.decode(signed(key, "missing"))).isInstanceOf(BadJwtException.class)
                .hasMessageContaining("Unknown");
    }

    private static String signed(ActiveKey key, String kid) throws Exception {
        JWSHeader.Builder header = new JWSHeader.Builder(JWSAlgorithm.RS256).type(com.nimbusds.jose.JOSEObjectType.JWT);
        if (kid != null) {
            header.keyID(kid);
        }
        SignedJWT jwt = new SignedJWT(header.build(), new JWTClaimsSet.Builder().subject("x").build());
        jwt.sign(new RSASSASigner(key.privateKey()));
        return jwt.serialize();
    }
}
