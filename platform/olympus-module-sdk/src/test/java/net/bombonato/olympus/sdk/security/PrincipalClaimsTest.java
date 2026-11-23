package net.bombonato.olympus.sdk.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import net.bombonato.olympus.sdk.testing.TenantTestSupport;

class PrincipalClaimsTest {

    private static final UUID TENANT = UUID.randomUUID();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static Jwt.Builder base() {
        return Jwt.withTokenValue("tok").header("alg", "RS256").issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60));
    }

    @Test
    void mapsRootFromStringAndIgnoresNullsInLists() {
        Jwt jwt = base().subject(UUID.randomUUID().toString())
                .claim(OlympusClaims.TENANT_ID, TENANT.toString())
                .claim(OlympusClaims.ROOT, "true")
                .claim(OlympusClaims.PERMISSIONS, Arrays.asList("A_READ", null))
                .claim(OlympusClaims.GROUPS, "not-a-list")
                .build();

        OlympusPrincipal p = OlympusPrincipal.fromJwt(jwt);

        assertThat(p.root()).isTrue();
        assertThat(p.permissions()).containsExactly("A_READ");
        assertThat(p.groups()).isEmpty();
        assertThat(p.tenantId()).isEqualTo(TENANT);
    }

    @Test
    void blankTenantMeansNoTenantAndNonBooleanRootIsFalse() {
        Jwt jwt = base().subject(UUID.randomUUID().toString())
                .claim(OlympusClaims.TENANT_ID, " ")
                .claim(OlympusClaims.ROOT, 1)
                .build();
        OlympusPrincipal p = OlympusPrincipal.fromJwt(jwt);
        assertThat(p.tenantId()).isNull();
        assertThat(p.root()).isFalse();
        assertThat(p.permissions()).isEmpty();
    }

    @Test
    void subjectIsMandatory() {
        assertThatThrownBy(() -> OlympusPrincipal.fromJwt(base().subject(" ").build()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OlympusPrincipal.fromJwt(base().claim("x", 1).build()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void hasAllAndRootBypass() {
        OlympusPrincipal user = new OlympusPrincipal(UUID.randomUUID(), "u", null, null, TENANT, "t", false,
                Set.of("A", "B"), List.of("G"), "en");
        assertThat(user.hasAll(List.of("A", "B"))).isTrue();
        assertThat(user.hasAll(List.of("A", "C"))).isFalse();
        assertThat(user.hasAny(List.of("Z", "A"))).isTrue();
        assertThat(user.hasAny(List.of("Z", "Y"))).isFalse();
        assertThat(user.hasAny((java.util.Collection<String>) null)).isFalse();
        assertThat(user.hasAny("Z", "B")).isTrue();
        assertThat(user.hasAny((String[]) null)).isFalse();

        OlympusPrincipal root = new OlympusPrincipal(UUID.randomUUID(), "r", null, null, TENANT, "t", true,
                null, null, null);
        assertThat(root.hasAll(List.of("ANY"))).isTrue();
        assertThat(root.hasAny("ANY")).isTrue();
        assertThat(root.hasAny(List.of("ANY"))).isTrue();
    }

    @Test
    void permissionCheckerReadsTheTenantScopedPrincipal() {
        PermissionChecker perm = new PermissionChecker();
        assertThat(perm.has("A")).isFalse();
        assertThat(perm.any("A")).isFalse();
        assertThat(perm.root()).isFalse();
        assertThat(CurrentUser.has("A")).isFalse();
        assertThat(CurrentUser.hasAny("A")).isFalse();
        assertThat(CurrentUser.isRoot()).isFalse();
        assertThatThrownBy(CurrentUser::get).isInstanceOf(IllegalStateException.class);

        OlympusPrincipal user = new OlympusPrincipal(UUID.randomUUID(), "u", null, null, TENANT, "t", false,
                Set.of("A"), null, null);
        Jwt jwt = base().subject(user.userId().toString()).claim(OlympusClaims.TENANT_ID, TENANT.toString())
                .claim(OlympusClaims.PERMISSIONS, List.of("A")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        TenantTestSupport.asUser(user, () -> {
            assertThat(perm.has("A")).isTrue();
            assertThat(perm.has("B")).isFalse();
            assertThat(perm.any("B", "A")).isTrue();
            assertThat(perm.any("B", "C")).isFalse();
            assertThat(perm.root()).isFalse();
            assertThat(CurrentUser.has("A")).isTrue();
            assertThat(CurrentUser.hasAny("B", "A")).isTrue();
            assertThat(CurrentUser.isRoot()).isFalse();
            assertThat(CurrentUser.get()).isEqualTo(user);
        });
        assertThat(CurrentUser.token()).contains("tok");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("x", null));
        assertThat(CurrentUser.token()).isEmpty();
    }
}
