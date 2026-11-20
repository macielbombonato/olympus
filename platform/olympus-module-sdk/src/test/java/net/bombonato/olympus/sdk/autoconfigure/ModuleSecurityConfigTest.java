package net.bombonato.olympus.sdk.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.util.Map;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.security.OlympusClaims;

class ModuleSecurityConfigTest {

    private static Jwt.Builder jwt() {
        return Jwt.withTokenValue("t").header("alg", "RS256").issuer("olympus")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
    }

    @Test
    void authoritiesMirrorRootAndPermissions() {
        var converter = OlympusModuleSecurityAutoConfiguration.authenticationConverter();

        var root = converter.convert(jwt().subject(UUID.randomUUID().toString()).claim(OlympusClaims.ROOT, true)
                .claim(OlympusClaims.PERMISSIONS, List.of("DEMO_READ")).build());
        assertThat(root.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_ROOT", "PERM_DEMO_READ");

        var user = converter.convert(jwt().subject(UUID.randomUUID().toString()).build());
        assertThat(user.getAuthorities()).isEmpty();

        var malformed = converter.convert(jwt().subject("not-a-uuid").claim(OlympusClaims.ROOT, true).build());
        assertThat(malformed.getAuthorities()).isEmpty();
    }

    @Test
    void tokensMustCarryIssuerAndAudience() {
        var validator = OlympusModuleSecurityAutoConfiguration.tokenValidator("olympus", "olympus");
        assertThat(validator.validate(jwt().audience(List.of("olympus")).build()).hasErrors()).isFalse();
        assertThat(validator.validate(jwt().audience(List.of("other")).build()).hasErrors()).isTrue();
        assertThat(validator.validate(jwt().claim("x", 1).build()).hasErrors()).isTrue();
    }

    @Test
    void defaultDecoderUsesTheConfiguredJwks() {
        OlympusModuleProperties props = new OlympusModuleProperties();
        JwtDecoder decoder = new OlympusModuleSecurityAutoConfiguration().jwtDecoder(props);
        assertThat(decoder).isInstanceOf(NimbusJwtDecoder.class);
    }

    @Test
    void readyEventLogsWithoutFailingForLocalAndRemoteBaseUrls() {
        ModuleManifest manifest = ModuleManifest.builder("demo", "Demo", "1").permission("DEMO_READ", "r").build();
        OlympusModuleProperties props = new OlympusModuleProperties();
        ModuleStartupLogger logger = new ModuleStartupLogger(manifest, props);
        assertThat(logger.lines("http://demo:1")).contains("UI: (none)");

        try (GenericApplicationContext ctx = new GenericApplicationContext()) {
            StandardEnvironment env = new StandardEnvironment();
            env.getPropertySources().addFirst(new MapPropertySource("t", Map.of("server.port", "9123")));
            ctx.setEnvironment(env);
            ctx.refresh();
            ApplicationReadyEvent event = new ApplicationReadyEvent(new SpringApplication(), new String[0], ctx,
                    Duration.ZERO);

            props.setPublicBaseUrl("http://localhost:9123");
            logger.onApplicationEvent(event);
            props.setPublicBaseUrl("http://demo-module:9123/");
            logger.onApplicationEvent(event);
        }

        assertThat(ModuleStartupLogger.isLocal("no-scheme")).isTrue();
        assertThat(ModuleStartupLogger.isLocal("http://bad host")).isTrue();
    }
}
