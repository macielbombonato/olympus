package net.bombonato.olympus.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;

class ServiceTokenEdgeTest {

    @Test
    void serviceTokensMintedForModuleBackupsNeverPassTheEdge() {
        OAuth2TokenValidator<Jwt> validator = GatewayRoutesConfig.tokenValidator("olympus");
        Jwt.Builder token = Jwt.withTokenValue("t").header("alg", "RS256").issuer("olympus")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));

        assertThat(validator.validate(token.build()).hasErrors()).isFalse();
        assertThat(validator.validate(token.claim(GatewayRoutesConfig.SERVICE_TOKEN_CLAIM, "olympus-backup").build())
                .hasErrors()).isTrue();
        assertThat(validator.validate(Jwt.withTokenValue("t").header("alg", "RS256").issuer("other")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build()).hasErrors()).isTrue();
    }
}
