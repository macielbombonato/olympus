package net.bombonato.olympus.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.audit.HttpAuditPublisher;
import net.bombonato.olympus.common.security.InternalKeyFilter;

@SpringBootTest(classes = SecurityTestApp.class, properties = {
        "olympus.internal-key=k",
        "olympus.audit-enabled=false",
        "olympus.public-paths=/open/**",
        "olympus.public-get-paths=/catalog"})
@AutoConfigureMockMvc
class OlympusSecurityAutoConfigurationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    AuditPublisher auditPublisher;

    @Test
    void anonymousRequestGetsProblem401() throws Exception {
        mvc.perform(get("/things"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("Authentication required"));
    }

    @Test
    void invalidTokenGets401() throws Exception {
        mvc.perform(get("/things").header("Authorization", "Bearer garbage"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication required"));
    }

    @Test
    void validTokenReachesControllerWithPrincipal() throws Exception {
        mvc.perform(get("/things").header("Authorization", "Bearer " + SecurityTestApp.USER_TOKEN))
                .andExpect(status().isOk())
                .andExpect(content().string("alice"));
    }

    @Test
    void methodSecurityUsesPermBean() throws Exception {
        mvc.perform(get("/things/admin").header("Authorization", "Bearer " + SecurityTestApp.USER_TOKEN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));
        mvc.perform(get("/things/admin").header("Authorization", "Bearer " + SecurityTestApp.ADMIN_TOKEN))
                .andExpect(status().isOk());
    }

    @Test
    void publicPathsAndPublicGetPaths() throws Exception {
        mvc.perform(get("/open/ping")).andExpect(status().isOk());
        mvc.perform(get("/catalog")).andExpect(status().isOk());
        mvc.perform(post("/catalog")).andExpect(status().isUnauthorized());
    }

    @Test
    void internalPathsNeedTheInternalKeyNotAToken() throws Exception {
        mvc.perform(post("/internal/ping")).andExpect(status().isForbidden());
        mvc.perform(post("/internal/ping").header(InternalKeyFilter.HEADER, "k"))
                .andExpect(status().isOk())
                .andExpect(content().string("internal"));
    }

    @Test
    void apiExceptionsBecomeProblemDetails() throws Exception {
        mvc.perform(get("/things/missing").header("Authorization", "Bearer " + SecurityTestApp.USER_TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Thing not found"));
    }

    @Test
    void defaultAuditPublisherIsHttp() {
        assertThat(auditPublisher).isInstanceOf(HttpAuditPublisher.class);
    }

    @Test
    void defaultDecoderValidatesIssuer() {
        OlympusProperties props = new OlympusProperties();
        props.setJwksUri("http://localhost:1/jwks.json");
        props.setIssuer("olympus");
        JwtDecoder decoder = new OlympusSecurityAutoConfiguration().jwtDecoder(props);
        assertThat(decoder).isInstanceOf(NimbusJwtDecoder.class);

        Jwt foreign = Jwt.withTokenValue("t").header("alg", "RS256").issuer("evil")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        Jwt ours = Jwt.withTokenValue("t").header("alg", "RS256").issuer("olympus")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        var validator = OlympusSecurityAutoConfiguration.tokenValidator("olympus");
        assertThat(validator.validate(foreign).hasErrors()).isTrue();
        assertThat(validator.validate(ours).hasErrors()).isFalse();
        assertThatThrownBy(() -> decoder.decode("not-a-jwt")).isInstanceOf(RuntimeException.class);
    }
}
