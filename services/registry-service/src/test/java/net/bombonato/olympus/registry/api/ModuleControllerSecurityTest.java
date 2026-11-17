package net.bombonato.olympus.registry.api;

import static net.bombonato.olympus.registry.TestData.principal;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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
import net.bombonato.olympus.registry.api.dto.InternalRoute;
import net.bombonato.olympus.registry.api.dto.UiModule;
import net.bombonato.olympus.registry.service.ModuleService;
import net.bombonato.olympus.registry.service.ModuleValidationException;

@WebMvcTest(controllers = {ModuleController.class, CatalogController.class},
        properties = "olympus.internal-key=test-internal-key")
@ImportAutoConfiguration(OlympusSecurityAutoConfiguration.class)
@Import(ProblemAdvice.class)
class ModuleControllerSecurityTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ModuleService service;
    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    AuditPublisher auditPublisher;

    private static RequestPostProcessor as(OlympusPrincipal p) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject(p.userId().toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        List<SimpleGrantedAuthority> authorities = p.permissions().stream()
                .map(x -> new SimpleGrantedAuthority("PERM_" + x)).toList();
        return authentication(new OlympusAuthentication(p, jwt, authorities));
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(get("/modules")).andExpect(status().isUnauthorized());
    }

    @Test
    void listRequiresModuleList() throws Exception {
        when(service.list()).thenReturn(List.of());
        mvc.perform(get("/modules").with(as(principal(false, "USER_LIST")))).andExpect(status().isForbidden());
        mvc.perform(get("/modules").with(as(principal(false, "MODULE_LIST")))).andExpect(status().isOk());
        mvc.perform(get("/modules").with(as(principal(true)))).andExpect(status().isOk());
    }

    @Test
    void createRequiresModuleManage() throws Exception {
        mvc.perform(post("/modules").with(as(principal(false, "MODULE_LIST")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void validationErrorsAreProblemDetailsWithFieldErrors() throws Exception {
        when(service.create(any())).thenThrow(new ModuleValidationException(Map.of("key", "key is required")));

        mvc.perform(post("/modules").with(as(principal(false, "MODULE_MANAGE")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors.key").value("key is required"));
    }

    @Test
    void uiModulesForAnyAuthenticatedCaller() throws Exception {
        when(service.uiModules(any())).thenReturn(
                List.of(new UiModule("example", "Example", null, "example", null, List.of(), Map.of())));

        mvc.perform(get("/ui/modules").with(as(principal(false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].key").value("example"));
    }

    @Test
    void permissionsCatalogForAnyAuthenticatedCaller() throws Exception {
        when(service.catalog()).thenReturn(List.of());
        mvc.perform(get("/permissions").with(as(principal(false)))).andExpect(status().isOk());
        mvc.perform(get("/permissions")).andExpect(status().isUnauthorized());
    }

    @Test
    void internalRoutesRequireInternalKey() throws Exception {
        when(service.routes()).thenReturn(List.of(new InternalRoute("example", "example", "http://e", List.of())));

        mvc.perform(get("/internal/routes")).andExpect(status().isForbidden());
        mvc.perform(get("/internal/routes").header("X-Internal-Key", "wrong")).andExpect(status().isForbidden());
        mvc.perform(get("/internal/routes").header("X-Internal-Key", "test-internal-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].routePrefix").value("example"));
    }
}
