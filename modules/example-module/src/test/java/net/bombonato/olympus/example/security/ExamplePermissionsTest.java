package net.bombonato.olympus.example.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class ExamplePermissionsTest {

    @Test
    void rootBypassesAnEmptyPermissionList() {
        Jwt jwt = jwt(true, List.of());
        assertTrue(ExamplePermissions.isRoot(jwt));
        assertTrue(ExamplePermissions.allowed(jwt, "EXAMPLE_TASK_DELETE"));
    }

    @Test
    void permissionClaimIsRequiredWhenNotRoot() {
        Jwt reader = jwt(false, List.of("EXAMPLE_TASK_READ"));
        assertTrue(ExamplePermissions.allowed(reader, "EXAMPLE_TASK_READ"));
        assertFalse(ExamplePermissions.allowed(reader, "EXAMPLE_TASK_WRITE"));
        assertFalse(ExamplePermissions.allowed(jwt(false, null), "EXAMPLE_TASK_READ"));
        assertFalse(ExamplePermissions.allowed(jwt(null, List.of()), "EXAMPLE_TASK_WRITE"));
        assertTrue(ExamplePermissions.allowed(jwt("true", List.of()), "EXAMPLE_TASK_WRITE"));
    }

    private static Jwt jwt(Object root, List<String> perms) {
        Jwt.Builder builder = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("user-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        if (root != null) {
            builder.claim("root", root);
        }
        if (perms != null) {
            builder.claim("perms", perms);
        }
        return builder.build();
    }
}
