package net.bombonato.olympus.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

class OlympusJwtConverterTest {

    private final OlympusJwtConverter converter = new OlympusJwtConverter();
    private final PermissionChecker perm = new PermissionChecker();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private Jwt jwt(boolean root, List<String> perms) {
        return Jwt.withTokenValue("t")
                .header("alg", "RS256")
                .subject(UUID.randomUUID().toString())
                .issuer("olympus")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim(OlympusClaims.USERNAME, "alice")
                .claim(OlympusClaims.TENANT, "default")
                .claim(OlympusClaims.TENANT_ID, UUID.randomUUID().toString())
                .claim(OlympusClaims.ROOT, root)
                .claim(OlympusClaims.PERMISSIONS, perms)
                .claim(OlympusClaims.GROUPS, List.of("Staff"))
                .build();
    }

    @Test
    void mapsClaimsToPrincipalAndAuthorities() {
        OlympusAuthentication auth = converter.convert(jwt(false, List.of("USER_LIST", "EXAMPLE_TASK_READ")));

        assertThat(auth.getPrincipal().username()).isEqualTo("alice");
        assertThat(auth.getPrincipal().tenantKey()).isEqualTo("default");
        assertThat(auth.getPrincipal().root()).isFalse();
        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("PERM_USER_LIST", "PERM_EXAMPLE_TASK_READ");
    }

    @Test
    void permissionCheckerHonoursGrantedPermissionsOnly() {
        SecurityContextHolder.getContext().setAuthentication(converter.convert(jwt(false, List.of("USER_LIST"))));

        assertThat(perm.has("USER_LIST")).isTrue();
        assertThat(perm.has("USER_REMOVE")).isFalse();
        assertThat(perm.any("USER_REMOVE", "USER_LIST")).isTrue();
        assertThat(perm.root()).isFalse();
    }

    @Test
    void rootBypassesEveryCheck() {
        OlympusAuthentication auth = converter.convert(jwt(true, List.of()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority).contains(OlympusJwtConverter.ROLE_ROOT);
        assertThat(perm.has("ANYTHING_AT_ALL")).isTrue();
        assertThat(perm.any("X", "Y")).isTrue();
    }

    @Test
    void anonymousHasNothing() {
        assertThat(perm.has("USER_LIST")).isFalse();
        assertThat(perm.root()).isFalse();
    }
}
