package net.bombonato.olympus.example;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.util.List;
import java.util.UUID;

import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;

/** Olympus-shaped access tokens for MockMvc (claims as issued by auth-service). */
final class TestTokens {

    static final UUID TENANT_A = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000a");
    static final UUID ADA = UUID.fromString("00000000-0000-0000-0000-0000000000ad");

    private TestTokens() {
    }

    static JwtRequestPostProcessor token(UUID tenant, boolean root, String... perms) {
        return jwt().jwt(builder -> builder
                .subject(ADA.toString())
                .claim("username", "ada")
                .claim("tenant", "tenant-a")
                .claim("tid", tenant.toString())
                .claim("root", root)
                .claim("perms", List.of(perms)));
    }
}
