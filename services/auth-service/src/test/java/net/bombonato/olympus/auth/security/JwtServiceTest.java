package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.OlympusClaims;

class JwtServiceTest {

    private static ActiveKey key;
    private static ActiveKey other;
    private static final JwtService jwt = new JwtService();

    @BeforeAll
    static void keys() {
        key = PemKeys.generate(2048);
        other = PemKeys.generate(2048);
    }

    @Test
    void issuesTokenThatVerifiesWithTheExpectedClaims() {
        UUID userId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        Instant issuedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String token = jwt.issue(claims(userId, tenantId, true, List.of("USER_VIEW", "USER_LIST"), List.of("Staff", "Root Group"), issuedAt, Duration.ofMinutes(15)),
                key.privateKey(), key.kid());

        Jwt decoded = decode(token, key.publicKey());

        assertThat(decoded.getHeaders()).containsEntry("kid", key.kid());
        assertThat(decoded.getSubject()).isEqualTo(userId.toString());
        assertThat(decoded.getClaimAsString("iss")).isEqualTo("olympus");
        assertThat(decoded.getAudience()).containsExactly("olympus");
        assertThat(decoded.getClaimAsString(OlympusClaims.USERNAME)).isEqualTo("rootuser");
        assertThat(decoded.getClaimAsString(OlympusClaims.NAME)).isEqualTo("Root User");
        assertThat(decoded.getClaimAsString(OlympusClaims.EMAIL)).isEqualTo("root@olympus.local");
        assertThat(decoded.getClaimAsString(OlympusClaims.TENANT)).isEqualTo("default");
        assertThat(decoded.getClaimAsString(OlympusClaims.TENANT_ID)).isEqualTo(tenantId.toString());
        assertThat(decoded.getClaimAsBoolean(OlympusClaims.ROOT)).isTrue();
        assertThat(decoded.getClaimAsStringList(OlympusClaims.PERMISSIONS)).containsExactly("USER_LIST", "USER_VIEW");
        assertThat(decoded.getClaimAsStringList(OlympusClaims.GROUPS)).containsExactly("Root Group", "Staff");
        assertThat(decoded.getClaimAsString(OlympusClaims.LOCALE)).isEqualTo("pt-BR");
        assertThat(decoded.getId()).isNotBlank();
        assertThat(decoded.getExpiresAt()).isEqualTo(issuedAt.plus(Duration.ofMinutes(15)));
    }

    @Test
    void rejectsTamperedToken() {
        String token = jwt.issue(sample(Instant.now(), Duration.ofMinutes(5)), key.privateKey(), key.kid());
        int dot = token.lastIndexOf('.');
        char flip = token.charAt(dot + 2) == 'a' ? 'b' : 'a';
        String tampered = token.substring(0, dot + 2) + flip + token.substring(dot + 3);

        assertThatThrownBy(() -> decode(tampered, key.publicKey())).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsExpiredToken() {
        Instant issuedAt = Instant.now().minus(Duration.ofMinutes(10)).truncatedTo(ChronoUnit.SECONDS);
        String token = jwt.issue(sample(issuedAt, Duration.ofMinutes(1)), key.privateKey(), key.kid());

        assertThatThrownBy(() -> decode(token, key.publicKey())).isInstanceOf(JwtException.class);
    }

    @Test
    void rejectsTokenSignedByAnotherKey() {
        String token = jwt.issue(sample(Instant.now(), Duration.ofMinutes(5)), key.privateKey(), key.kid());

        assertThatThrownBy(() -> decode(token, other.publicKey())).isInstanceOf(JwtException.class);
    }

    @Test
    void jwksContainsKidAndNoPrivateMaterial() {
        Map<String, Object> document = jwt.jwks(List.of(new JwtService.JwkMaterial(key.publicKey(), key.kid())));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) document.get("keys");
        assertThat(keys).hasSize(1);
        assertThat(keys.get(0)).containsEntry("kid", key.kid()).containsEntry("kty", "RSA");
        assertThat(keys.get(0)).containsKeys("n", "e");
        assertThat(keys.get(0)).doesNotContainKeys("d", "p", "q", "dp", "dq", "qi", "oth");
    }

    @Test
    void pemRoundTripSignsATokenTheDerivedPublicKeyAccepts() {
        String pem = PemKeys.toPrivatePem(key.privateKey());
        ActiveKey parsed = PemKeys.fromPrivatePem(pem);

        assertThat(parsed.kid()).isEqualTo(key.kid());
        String token = jwt.issue(sample(Instant.now(), Duration.ofMinutes(5)), parsed.privateKey(), parsed.kid());
        assertThat(decode(token, parsed.publicKey()).getClaimAsString(OlympusClaims.USERNAME)).isEqualTo("rootuser");
    }

    private static Jwt decode(String token, RSAPublicKey publicKey) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
        decoder.setJwtValidator(OlympusSecurityAutoConfiguration.tokenValidator("olympus"));
        return decoder.decode(token);
    }

    private static JwtService.AccessClaims sample(Instant issuedAt, Duration ttl) {
        return claims(UUID.randomUUID(), UUID.randomUUID(), false, List.of("USER_LIST"), List.of("Users"), issuedAt, ttl);
    }

    private static JwtService.AccessClaims claims(UUID userId, UUID tenantId, boolean root, List<String> perms,
            List<String> groups, Instant issuedAt, Duration ttl) {
        return new JwtService.AccessClaims(userId, "rootuser", "Root User", "root@olympus.local", "default", tenantId,
                root, perms, groups, "pt-BR", "olympus", issuedAt, ttl);
    }
}
