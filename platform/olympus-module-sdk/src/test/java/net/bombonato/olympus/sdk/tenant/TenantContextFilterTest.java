package net.bombonato.olympus.sdk.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import net.bombonato.olympus.sdk.security.OlympusClaims;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;

class TenantContextFilterTest {

    private static final UUID TENANT = UUID.randomUUID();

    private final TenantContextFilter filter = new TenantContextFilter();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private static Jwt.Builder jwt() {
        return Jwt.withTokenValue("t").header("alg", "RS256").subject(UUID.randomUUID().toString())
                .claim(OlympusClaims.USERNAME, "ada");
    }

    private MockHttpServletResponse run(AtomicReference<UUID> seenTenant) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/notes");
        req.setRequestURI("/notes");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = (rq, rs) -> seenTenant.set(TenantContext.currentTenantId().orElse(null));
        filter.doFilter(req, res, chain);
        return res;
    }

    @Test
    void anonymousRequestRunsWithoutTenant() throws Exception {
        AtomicReference<UUID> seen = new AtomicReference<>(UUID.randomUUID());
        assertThat(run(seen).getStatus()).isEqualTo(200);
        assertThat(seen.get()).isNull();
    }

    @Test
    void validTokenOpensAndClosesTheTenantScope() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt().claim(OlympusClaims.TENANT_ID, TENANT.toString()).build(), List.of()));
        AtomicReference<UUID> seen = new AtomicReference<>();

        assertThat(run(seen).getStatus()).isEqualTo(200);
        assertThat(seen.get()).isEqualTo(TENANT);
        assertThat(TenantContext.currentTenantId()).isEmpty();
    }

    @Test
    void tokenWithoutTenantIsForbidden() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt().build(), List.of()));
        MockHttpServletResponse res = run(new AtomicReference<>());
        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentAsString()).contains("Token has no tenant").contains("\"instance\":\"/notes\"");
    }

    @Test
    void malformedClaimsAreUnauthorizedAndClearTheContext() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt().claim(OlympusClaims.TENANT_ID, "not-a-uuid").build(), List.of()));
        MockHttpServletResponse res = run(new AtomicReference<>());
        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void onlyAuthenticatedJwtPrincipalsCount() {
        assertThat(TenantContextFilter.jwt(null)).isNull();
        TestingAuthenticationToken notAuthenticated = new TestingAuthenticationToken(jwt().build(), null);
        notAuthenticated.setAuthenticated(false);
        assertThat(TenantContextFilter.jwt(notAuthenticated)).isNull();
        assertThat(TenantContextFilter.jwt(new TestingAuthenticationToken("user", null, "ROLE_X"))).isNull();
    }

    @Test
    void callAsRestoresTheOuterScope() {
        OlympusPrincipal user = new OlympusPrincipal(UUID.randomUUID(), "ada", null, null, TENANT, "acme", false,
                null, null, null);
        TenantContext.open(user);
        UUID other = UUID.randomUUID();

        UUID inside = TenantContext.callAs(other, () -> {
            assertThat(TenantContext.currentPrincipal()).isEmpty();
            return TenantContext.requireTenantId();
        });

        assertThat(inside).isEqualTo(other);
        assertThat(TenantContext.requireTenantId()).isEqualTo(TENANT);
        assertThat(TenantContext.currentPrincipal()).contains(user);

        AtomicReference<UUID> ran = new AtomicReference<>();
        TenantContext.clear();
        TenantContext.runAs(other, () -> ran.set(TenantContext.requireTenantId()));
        assertThat(ran.get()).isEqualTo(other);
        assertThat(TenantContext.currentTenantId()).isEmpty();
        assertThatThrownBy(TenantContext::requireTenantId).isInstanceOf(TenantMissingException.class);
        assertThatThrownBy(() -> new TenantContext.Scope(null, null)).isInstanceOf(NullPointerException.class);
    }
}
