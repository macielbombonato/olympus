package net.bombonato.olympus.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

class PrincipalAndPermissionTest {

    private final PermissionChecker perm = new PermissionChecker();
    private final UUID userId = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private OlympusPrincipal principal(boolean root, String... perms) {
        return new OlympusPrincipal(userId, "bob", "Bob", "b@x", "default", UUID.randomUUID(), root,
                Set.of(perms), List.of(), "en");
    }

    private void login(OlympusPrincipal p) {
        Jwt jwt = Jwt.withTokenValue("raw-token").header("alg", "none").subject(p.userId().toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new OlympusAuthentication(p, jwt, List.of()));
    }

    @Test
    void rootHasEverything() {
        OlympusPrincipal root = principal(true);
        assertThat(root.has("ANY")).isTrue();
        assertThat(root.hasAny("A", "B")).isTrue();
    }

    @Test
    void regularPrincipalNeedsExplicitPermission() {
        OlympusPrincipal p = principal(false, "USER_LIST");
        assertThat(p.has("USER_LIST")).isTrue();
        assertThat(p.has("USER_EDIT")).isFalse();
        assertThat(p.hasAny("USER_EDIT", "USER_LIST")).isTrue();
        assertThat(p.hasAny("USER_EDIT")).isFalse();
    }

    @Test
    void checkerDeniesEverythingWithoutAuthentication() {
        assertThat(perm.has("X")).isFalse();
        assertThat(perm.any("X")).isFalse();
        assertThat(perm.root()).isFalse();
        assertThat(perm.self(userId)).isFalse();
        assertThat(CurrentUser.find()).isEmpty();
        assertThat(CurrentUser.token()).isEmpty();
        assertThatThrownBy(CurrentUser::get).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void checkerIgnoresForeignAuthenticationTypes() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("u", "p"));
        assertThat(CurrentUser.find()).isEmpty();
        assertThat(CurrentUser.token()).isEmpty();
    }

    @Test
    void selfOrPermission() {
        login(principal(false, "USER_VIEW"));
        assertThat(perm.self(userId)).isTrue();
        assertThat(perm.self(UUID.randomUUID())).isFalse();
        assertThat(perm.selfOr(UUID.randomUUID(), "USER_VIEW")).isTrue();
        assertThat(perm.selfOr(UUID.randomUUID(), "USER_EDIT")).isFalse();
        assertThat(perm.selfOr(userId, "USER_EDIT")).isTrue();
    }

    @Test
    void authenticationExposesTokenAndName() {
        login(principal(true));
        OlympusAuthentication auth = (OlympusAuthentication) SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth.getName()).isEqualTo("bob");
        assertThat(auth.getCredentials()).isEqualTo("raw-token");
        assertThat(auth.isAuthenticated()).isTrue();
        assertThat(CurrentUser.token()).contains("raw-token");
        assertThat(CurrentUser.get().username()).isEqualTo("bob");
        assertThat(perm.root()).isTrue();
    }

    @Test
    void corePermissionsAreCategorizedAndDescribed() {
        assertThat(CorePermission.values()).allSatisfy(p -> {
            assertThat(p.category()).isNotBlank();
            assertThat(p.description()).isNotBlank();
        });
        assertThat(Arrays.stream(CorePermission.values()).map(CorePermission::category))
                .contains("users", "groups", "tenants", "modules", "audit", "files");
    }
}
