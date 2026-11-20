package net.bombonato.olympus.common.config;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusClaims;
import net.bombonato.olympus.common.web.ApiException;

/** Minimal servlet app wired only by the olympus-common auto-configurations. */
@SpringBootConfiguration
@EnableAutoConfiguration
public class SecurityTestApp {

    public static final String USER_TOKEN = "user-token";
    public static final String ADMIN_TOKEN = "admin-token";

    @Bean
    JwtDecoder testJwtDecoder() {
        return token -> switch (token) {
            case USER_TOKEN -> jwt(token, List.of("THING_READ"));
            case ADMIN_TOKEN -> jwt(token, List.of("THING_READ", "THING_ADMIN"));
            default -> throw new BadJwtException("bad token");
        };
    }

    private static Jwt jwt(String token, List<String> perms) {
        return Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject(UUID.randomUUID().toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim(OlympusClaims.USERNAME, "alice")
                .claim(OlympusClaims.TENANT, "default")
                .claim(OlympusClaims.PERMISSIONS, perms)
                .build();
    }

    @RestController
    static class ThingController {

        @GetMapping("/things")
        String list() {
            return CurrentUser.get().username();
        }

        @GetMapping("/things/admin")
        @PreAuthorize("@perm.has('THING_ADMIN')")
        String admin() {
            return "admin";
        }

        @GetMapping("/open/ping")
        String open() {
            return "pong";
        }

        @GetMapping("/catalog")
        String catalog() {
            return "catalog";
        }

        @PostMapping("/catalog")
        String writeCatalog() {
            return "written";
        }

        @PostMapping("/internal/ping")
        String internal() {
            return "internal";
        }

        @GetMapping("/things/missing")
        String missing() {
            throw ApiException.notFound("Thing");
        }
    }
}
