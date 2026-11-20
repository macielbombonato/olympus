package net.bombonato.olympus.registry.api;

import static net.bombonato.olympus.registry.TestData.module;
import static net.bombonato.olympus.registry.TestData.principal;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.OlympusAuthentication;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ProblemAdvice;
import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.service.ModuleService;

@WebMvcTest(controllers = ModuleController.class, properties = "olympus.internal-key=test-internal-key")
@ImportAutoConfiguration(OlympusSecurityAutoConfiguration.class)
@Import({ProblemAdvice.class, RegistryProblemAdvice.class})
class ModuleControllerEndpointsTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ModuleService service;
    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    AuditPublisher auditPublisher;

    private final UUID id = UUID.randomUUID();
    private final ModuleResponse response = ModuleResponse.of(module("example", true, List.of("EXAMPLE_READ"), List.of()));

    private static RequestPostProcessor root() {
        OlympusPrincipal p = principal(true);
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject(p.userId().toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        return authentication(new OlympusAuthentication(p, jwt, List.of()));
    }

    @Test
    void getUpdateAndLifecycleEndpointsDelegateToTheService() throws Exception {
        when(service.get(id)).thenReturn(response);
        when(service.update(eq(id), any())).thenReturn(response);
        when(service.setEnabled(id, true)).thenReturn(response);
        when(service.setEnabled(id, false)).thenReturn(response);
        when(service.refreshManifest(id)).thenReturn(response);
        when(service.healthCheck(id)).thenReturn(response);

        mvc.perform(get("/modules/{id}", id).with(root())).andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("example"));
        mvc.perform(put("/modules/{id}", id).with(root()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Example\"}")).andExpect(status().isOk());
        mvc.perform(patch("/modules/{id}/enable", id).with(root())).andExpect(status().isOk());
        mvc.perform(patch("/modules/{id}/disable", id).with(root())).andExpect(status().isOk());
        mvc.perform(post("/modules/{id}/refresh-manifest", id).with(root())).andExpect(status().isOk());
        mvc.perform(post("/modules/{id}/health-check", id).with(root())).andExpect(status().isOk());
        mvc.perform(delete("/modules/{id}", id).with(root())).andExpect(status().isNoContent());
        verify(service).delete(id);
    }

    @Test
    void createReturns201() throws Exception {
        when(service.create(any())).thenReturn(response);
        mvc.perform(post("/modules").with(root()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baseUrl\":\"http://example:8090\",\"importManifest\":true}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.routePrefix").value("example"));
    }

    @Test
    void previewValidatesBodyAndReturnsManifest() throws Exception {
        when(service.preview("http://example:8090")).thenReturn(new Manifest("example", "Example", "1", null,
                "example", null, null, List.of(), List.of(), List.of(), Map.of()));

        mvc.perform(post("/modules/manifest-preview").with(root()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baseUrl\":\"http://example:8090\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("example"));
        mvc.perform(post("/modules/manifest-preview").with(root()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baseUrl\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void malformedJsonIsBadRequest() throws Exception {
        mvc.perform(post("/modules").with(root()).contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Malformed JSON request body"));
    }
}
