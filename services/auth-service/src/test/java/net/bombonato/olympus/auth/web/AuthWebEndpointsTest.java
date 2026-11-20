package net.bombonato.olympus.auth.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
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
import java.util.Set;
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

import net.bombonato.olympus.auth.api.GroupResponse;
import net.bombonato.olympus.auth.api.PublicTenantResponse;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.service.GroupService;
import net.bombonato.olympus.auth.service.MeService;
import net.bombonato.olympus.auth.service.TenantService;
import net.bombonato.olympus.auth.service.UserService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.OlympusAuthentication;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.PageResponse;
import net.bombonato.olympus.common.web.ProblemAdvice;

@WebMvcTest(
        controllers = {GroupController.class, TenantController.class, UserController.class,
            MeController.class, JwksController.class},
        properties = {"olympus.internal-key=test-internal-key",
            "olympus.public-paths=/.well-known/**,/tenants/public/**"})
@ImportAutoConfiguration(OlympusSecurityAutoConfiguration.class)
@Import(ProblemAdvice.class)
class AuthWebEndpointsTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GroupService groups;
    @MockitoBean
    TenantService tenants;
    @MockitoBean
    UserService users;
    @MockitoBean
    MeService me;
    @MockitoBean
    SigningKeyProvider keys;
    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    AuditPublisher auditPublisher;

    private final UUID id = UUID.randomUUID();

    private static RequestPostProcessor as(boolean root, String... permissions) {
        OlympusPrincipal p = new OlympusPrincipal(UUID.randomUUID(), "ada", "Ada", "ada@x.io", "default",
                UUID.randomUUID(), root, Set.of(permissions), List.of(), "en");
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject(p.userId().toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        return authentication(new OlympusAuthentication(p, jwt, List.of()));
    }

    private static String json(String body) {
        return body.replace('\'', '"');
    }

    @Test
    void publicEndpoints() throws Exception {
        when(keys.jwks()).thenReturn(Map.of("keys", List.of()));
        when(tenants.publicBranding("acme")).thenReturn(new PublicTenantResponse("Acme", "olympus", "bolt"));

        mvc.perform(get("/.well-known/jwks.json")).andExpect(status().isOk()).andExpect(jsonPath("$.keys").isArray());
        mvc.perform(get("/tenants/public/branding").param("tenant", "acme")).andExpect(status().isOk())
                .andExpect(jsonPath("$.appName").value("Acme"));
    }

    @Test
    void groupEndpoints() throws Exception {
        GroupResponse g = new GroupResponse(id, "Ops", null, "ACTIVE", false, false, List.of(), 0, null, null);
        when(groups.list(anyInt(), anyInt(), any())).thenReturn(new PageResponse<>(List.of(g), 0, 20, 1, 1));
        when(groups.all()).thenReturn(List.of(g));
        when(groups.get(id)).thenReturn(g);
        when(groups.members(id)).thenReturn(List.of());
        when(groups.create(any())).thenReturn(g);
        when(groups.update(eq(id), any())).thenReturn(g);
        when(groups.lock(id)).thenReturn(g);
        when(groups.unlock(id)).thenReturn(g);
        RequestPostProcessor root = as(true);
        String body = json("{'name':'Ops','permissions':[]}");

        mvc.perform(get("/groups").with(root)).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].name").value("Ops"));
        mvc.perform(get("/groups/all").with(root)).andExpect(status().isOk());
        mvc.perform(get("/groups/{id}", id).with(root)).andExpect(status().isOk());
        mvc.perform(get("/groups/{id}/members", id).with(root)).andExpect(status().isOk());
        mvc.perform(post("/groups").with(root).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(put("/groups/{id}", id).with(root).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(patch("/groups/{id}/lock", id).with(root)).andExpect(status().isOk());
        mvc.perform(patch("/groups/{id}/unlock", id).with(root)).andExpect(status().isOk());
        mvc.perform(delete("/groups/{id}", id).with(root)).andExpect(status().isNoContent());
        verify(groups).delete(id);
        mvc.perform(get("/groups").with(as(false))).andExpect(status().isForbidden());
    }

    @Test
    void tenantEndpoints() throws Exception {
        when(tenants.list(anyInt(), anyInt(), any())).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));
        when(tenants.all()).thenReturn(List.of());
        RequestPostProcessor root = as(true);
        String body = json("{'key':'acme','name':'Acme'}");

        mvc.perform(get("/tenants").with(root)).andExpect(status().isOk());
        mvc.perform(get("/tenants/all").with(root)).andExpect(status().isOk());
        mvc.perform(get("/tenants/{id}", id).with(root)).andExpect(status().isOk());
        mvc.perform(post("/tenants").with(root).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(put("/tenants/{id}", id).with(root).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        mvc.perform(patch("/tenants/{id}/lock", id).with(root)).andExpect(status().isOk());
        mvc.perform(patch("/tenants/{id}/unlock", id).with(root)).andExpect(status().isOk());
        mvc.perform(delete("/tenants/{id}", id).with(root)).andExpect(status().isNoContent());
        verify(tenants).delete(id);
        mvc.perform(post("/tenants").with(as(false, "TENANT_LIST")).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isForbidden());
    }

    @Test
    void userEndpoints() throws Exception {
        when(users.list(anyInt(), anyInt(), any(), anyBoolean())).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));
        RequestPostProcessor root = as(true);
        String create = json("{'username':'bob','name':'Bob','email':'bob@x.io','password':'password1'}");
        String update = json("{'name':'Bob','email':'bob@x.io','groupIds':[],'permissions':[]}");

        mvc.perform(get("/users").param("allTenants", "true").with(root)).andExpect(status().isOk());
        verify(users).list(0, 20, null, true);
        mvc.perform(get("/users/{id}", id).with(root)).andExpect(status().isOk());
        mvc.perform(post("/users").with(root).contentType(MediaType.APPLICATION_JSON).content(create))
                .andExpect(status().isOk());
        mvc.perform(put("/users/{id}", id).with(root).contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isOk());
        mvc.perform(put("/users/{id}/password", id).with(root).contentType(MediaType.APPLICATION_JSON)
                .content(json("{'newPassword':'password1'}"))).andExpect(status().isNoContent());
        verify(users).changePassword(id, "password1");
        mvc.perform(patch("/users/{id}/lock", id).with(root)).andExpect(status().isOk());
        mvc.perform(patch("/users/{id}/unlock", id).with(root)).andExpect(status().isOk());
        mvc.perform(delete("/users/{id}", id).with(root)).andExpect(status().isNoContent());
        verify(users).delete(id);
        mvc.perform(post("/users").with(root).contentType(MediaType.APPLICATION_JSON)
                .content(json("{'username':'bob'}"))).andExpect(status().isBadRequest());
    }

    @Test
    void meEndpoints() throws Exception {
        RequestPostProcessor user = as(false);

        mvc.perform(get("/me").with(user)).andExpect(status().isOk());
        mvc.perform(put("/me").with(user).contentType(MediaType.APPLICATION_JSON)
                .content(json("{'name':'Ada','email':'ada@x.io'}"))).andExpect(status().isOk());
        mvc.perform(post("/me/password").with(user).contentType(MediaType.APPLICATION_JSON)
                .content(json("{'currentPassword':'old','newPassword':'new-password'}"))).andExpect(status().isNoContent());
        verify(me).changePassword("old", "new-password");
        mvc.perform(get("/me")).andExpect(status().isUnauthorized());
    }
}
