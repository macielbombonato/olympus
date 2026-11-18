package net.bombonato.olympus.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.sdk.testapp.TestModuleApplication;

@SpringBootTest(classes = TestModuleApplication.class)
@AutoConfigureMockMvc
class ModuleWebSecurityTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Test
    void manifestIsPublicAndFrameableBySameOrigin() throws Exception {
        mvc.perform(get("/.well-known/module-manifest"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                .andExpect(header().string("Content-Security-Policy", "frame-ancestors 'self'"))
                .andExpect(jsonPath("$.key").value("notes"))
                .andExpect(jsonPath("$.routePrefix").value("notes"))
                .andExpect(jsonPath("$.healthPath").value("/actuator/health"))
                .andExpect(jsonPath("$.ui.url").value("/api/modules/notes/ui/index.html"))
                .andExpect(jsonPath("$.publicPaths[0]").value("/ui/**"))
                .andExpect(jsonPath("$.permissions[0].key").value("NOTES_READ"))
                .andExpect(jsonPath("$.i18n['pt-BR'].menu.notes").value("Notas"));
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void businessEndpointsNeedAToken() throws Exception {
        mvc.perform(get("/notes"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication required"));
    }

    @Test
    void tokenWithoutTenantIsRejected() throws Exception {
        mvc.perform(get("/notes").with(jwt().jwt(b -> b.subject(UUID.randomUUID().toString()).claim("root", true))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Token has no tenant"));
    }

    @Test
    void malformedIdentityClaimsAreUnauthorized() throws Exception {
        mvc.perform(get("/notes").with(jwt().jwt(b -> b.subject("not-a-uuid").claim("tid", TENANT_A.toString()))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingPermissionIsForbiddenAndGrantedPermissionPasses() throws Exception {
        mvc.perform(get("/notes").with(token(TENANT_A, false)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));
        mvc.perform(get("/notes").with(token(TENANT_A, false, "NOTES_READ"))).andExpect(status().isOk());
        mvc.perform(post("/notes").with(token(TENANT_A, false, "NOTES_READ"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void rootBypassesPermissionsButStaysInsideItsTenant() throws Exception {
        UUID idOfA = create(token(TENANT_A, false, "NOTES_READ", "NOTES_WRITE"), "A only");

        mvc.perform(get("/notes/" + idOfA).with(token(TENANT_B, true)))
                .andExpect(status().isNotFound());
        String listOfB = mvc.perform(get("/notes").with(token(TENANT_B, true)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(listOfB).doesNotContain(idOfA.toString());
        mvc.perform(delete("/notes/" + idOfA).with(token(TENANT_B, true))).andExpect(status().isNotFound());

        mvc.perform(get("/notes/" + idOfA).with(token(TENANT_A, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("A only"))
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()));
    }

    @Test
    void createStampsTenantAndCreator() throws Exception {
        UUID user = UUID.randomUUID();
        String body = mvc.perform(post("/notes")
                        .with(jwt().jwt(b -> b.subject(user.toString()).claim("username", "ada")
                                .claim("tid", TENANT_A.toString()).claim("perms", List.of("NOTES_WRITE")))
                                .authorities(List.of()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"mine\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode created = json.readTree(body);
        assertThat(created.get("tenantId").asText()).isEqualTo(TENANT_A.toString());
        assertThat(created.get("createdBy").asText()).isEqualTo(user.toString());
    }

    private UUID create(JwtRequestPostProcessor token, String title) throws Exception {
        String body = mvc.perform(post("/notes").with(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asText());
    }

    static JwtRequestPostProcessor token(UUID tenant, boolean root, String... perms) {
        return jwt().jwt(b -> b.subject(UUID.randomUUID().toString())
                .claim("username", "ada")
                .claim("tenant", "t-" + tenant)
                .claim("tid", tenant.toString())
                .claim("root", root)
                .claim("perms", List.of(perms)));
    }
}
