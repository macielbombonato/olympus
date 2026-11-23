package net.bombonato.olympus.sdk.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

import net.bombonato.olympus.sdk.security.OlympusClaims;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.tenant.TenantContext;

class TestingSupportTest {

    @Test
    void buildsClaimsPrincipalJwtAndPostProcessors() {
        PrincipalClaims defaults = PrincipalClaims.user(OlympusTestTokens.TENANT_A, "DEMO_READ");
        assertThat(defaults.toPrincipal().has("DEMO_READ")).isTrue();
        assertThat(defaults.toPrincipal().root()).isFalse();

        PrincipalClaims root = PrincipalClaims.root(OlympusTestTokens.TENANT_B);
        assertThat(root.root()).isTrue();
        assertThat(root.groups()).containsExactly("Root Group");

        PrincipalClaims custom = PrincipalClaims.builder()
                .userId(OlympusTestTokens.USER_BOB)
                .username("bob")
                .name("Bob")
                .email("bob@olympus.local")
                .tenantId(OlympusTestTokens.TENANT_B)
                .tenantKey("beta")
                .permissions(Set.of("DEMO_WRITE"))
                .groups(null)
                .audience(null)
                .locale("pt-BR")
                .issuer("custom-issuer")
                .build();

        Jwt jwt = OlympusTestTokens.jwt(custom);
        assertThat(jwt.getSubject()).isEqualTo(OlympusTestTokens.USER_BOB.toString());
        assertThat(jwt.getClaimAsString(OlympusClaims.TENANT)).isEqualTo("beta");
        assertThat(jwt.getAudience()).containsExactly(OlympusClaims.AUDIENCE);

        OlympusPrincipal parsed = OlympusPrincipal.fromJwt(jwt);
        assertThat(parsed.locale()).isEqualTo("pt-BR");
        assertThat(parsed.has("DEMO_WRITE")).isTrue();

        assertThat(OlympusTestTokens.token(OlympusTestTokens.TENANT_A, false, "DEMO_READ")
                .postProcessRequest(new MockHttpServletRequest())).isNotNull();
        assertThat(OlympusTestTokens.token(OlympusTestTokens.TENANT_B, true)
                .postProcessRequest(new MockHttpServletRequest())).isNotNull();
        assertThat(OlympusTestTokens.tokenWithoutTenant(false, "DEMO_READ")
                .postProcessRequest(new MockHttpServletRequest())).isNotNull();

        PrincipalClaims noTenant = new PrincipalClaims(
                OlympusTestTokens.USER_ADA, "ada", "Ada", "ada@x", null, null, false, null, List.of(), "en",
                "olympus", List.of("olympus"));
        assertThat(noTenant.toJwt().getClaims()).doesNotContainKeys(OlympusClaims.TENANT_ID, OlympusClaims.TENANT);
    }

    @Test
    void executesCallbacksWithinScopedUserAndTenant() {
        PrincipalClaims claims = PrincipalClaims.user(OlympusTestTokens.TENANT_A, "DEMO_READ");
        UUID seenUserTenant = TenantTestSupport.callAsUser(claims, TenantContext::requireTenantId);
        assertThat(seenUserTenant).isEqualTo(OlympusTestTokens.TENANT_A);

        UUID seenDirectUserTenant = TenantTestSupport.callAsUser(claims.toPrincipal(), TenantContext::requireTenantId);
        assertThat(seenDirectUserTenant).isEqualTo(OlympusTestTokens.TENANT_A);

        TenantTestSupport.asUser(claims, () -> assertThat(TenantContext.requireTenantId()).isEqualTo(OlympusTestTokens.TENANT_A));

        UUID seenTenant = TenantTestSupport.callAsTenant(OlympusTestTokens.TENANT_B, TenantContext::requireTenantId);
        assertThat(seenTenant).isEqualTo(OlympusTestTokens.TENANT_B);
        TenantTestSupport.asTenant(OlympusTestTokens.TENANT_B,
                () -> assertThat(TenantContext.requireTenantId()).isEqualTo(OlympusTestTokens.TENANT_B));
    }
}
