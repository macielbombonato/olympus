package net.bombonato.olympus.sdk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class OlympusPrincipalTest {

    @Test
    void mapsTheOlympusClaims() {
        UUID user = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        OlympusPrincipal principal = OlympusPrincipal.fromJwt(jwt(user.toString())
                .claim("username", "ada").claim("name", "Ada").claim("email", "ada@x.io")
                .claim("tenant", "acme").claim("tid", tenant.toString())
                .claim("root", false).claim("perms", List.of("EXAMPLE_TASK_READ"))
                .claim("groups", List.of("Staff")).claim("locale", "pt-BR").build());

        assertThat(principal.userId()).isEqualTo(user);
        assertThat(principal.tenantId()).isEqualTo(tenant);
        assertThat(principal.tenantKey()).isEqualTo("acme");
        assertThat(principal.locale()).isEqualTo("pt-BR");
        assertThat(principal.has("EXAMPLE_TASK_READ")).isTrue();
        assertThat(principal.has("EXAMPLE_TASK_WRITE")).isFalse();
        assertThat(principal.hasAll(List.of("EXAMPLE_TASK_READ", "EXAMPLE_TASK_WRITE"))).isFalse();
    }

    @Test
    void rootPassesEveryPermissionCheck() {
        OlympusPrincipal root = OlympusPrincipal.fromJwt(jwt(UUID.randomUUID().toString()).claim("root", true).build());
        assertThat(root.has("ANYTHING")).isTrue();
        assertThat(root.hasAll(List.of("A", "B"))).isTrue();
        assertThat(root.tenantId()).isNull();
    }

    @Test
    void rejectsMalformedIdentity() {
        assertThatThrownBy(() -> OlympusPrincipal.fromJwt(jwt("nope").build())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OlympusPrincipal.fromJwt(jwt(UUID.randomUUID().toString()).claim("tid", "x").build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Jwt.Builder jwt(String subject) {
        return Jwt.withTokenValue("t").header("alg", "RS256").subject(subject);
    }
}
