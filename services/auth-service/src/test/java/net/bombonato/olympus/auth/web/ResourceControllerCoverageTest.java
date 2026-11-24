package net.bombonato.olympus.auth.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import net.bombonato.olympus.auth.api.GroupRef;
import net.bombonato.olympus.auth.api.GroupResponse;
import net.bombonato.olympus.auth.api.Me;
import net.bombonato.olympus.auth.api.MeTenant;
import net.bombonato.olympus.auth.api.PublicTenantResponse;
import net.bombonato.olympus.auth.api.TenantResponse;
import net.bombonato.olympus.auth.api.UserResponse;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.service.GroupService;
import net.bombonato.olympus.auth.service.MeService;
import net.bombonato.olympus.auth.service.TenantService;
import net.bombonato.olympus.auth.service.UserService;
import net.bombonato.olympus.common.web.PageResponse;

class ResourceControllerCoverageTest {

    @Test
    void userRoutesDelegateToTheService() throws Exception {
        UserService users = mock(UserService.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new UserController(users)).build();
        UUID id = UUID.randomUUID();
        UserResponse body = user(id);
        when(users.list(1, 5, "ada", true)).thenReturn(new PageResponse<>(List.of(body), 1, 5, 1, 1));
        when(users.get(id)).thenReturn(body);
        when(users.create(org.mockito.ArgumentMatchers.any())).thenReturn(body);
        when(users.update(org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.any())).thenReturn(body);
        when(users.lock(id)).thenReturn(body);
        when(users.unlock(id)).thenReturn(body);

        mvc.perform(get("/users").param("page", "1").param("size", "5").param("q", "ada").param("allTenants", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].username").value("ada"));
        mvc.perform(get("/users/" + id)).andExpect(jsonPath("$.email").value("ada@example.com"));
        mvc.perform(post("/users").contentType(MediaType.APPLICATION_JSON).content(userJson())).andExpect(status().isOk());
        mvc.perform(put("/users/" + id).contentType(MediaType.APPLICATION_JSON).content(updateJson())).andExpect(status().isOk());
        mvc.perform(put("/users/" + id + "/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"long-enough\"}")).andExpect(status().isNoContent());
        mvc.perform(patch("/users/" + id + "/lock")).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(patch("/users/" + id + "/unlock")).andExpect(status().isOk());
        mvc.perform(delete("/users/" + id)).andExpect(status().isNoContent());

        verify(users).changePassword(id, "long-enough");
        verify(users).delete(id);
    }

    @Test
    void groupRoutesDelegateToTheService() throws Exception {
        GroupService groups = mock(GroupService.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new GroupController(groups)).build();
        UUID id = UUID.randomUUID();
        GroupResponse body = new GroupResponse(id, "Ops", "desk", "ACTIVE", false, false, List.of("USER_LIST"), 1, null, null);
        when(groups.list(0, 20, null)).thenReturn(new PageResponse<>(List.of(body), 0, 20, 1, 1));
        when(groups.all()).thenReturn(List.of(body));
        when(groups.get(id)).thenReturn(body);
        when(groups.members(id)).thenReturn(List.of(user(UUID.randomUUID())));
        when(groups.create(org.mockito.ArgumentMatchers.any())).thenReturn(body);
        when(groups.update(org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.any())).thenReturn(body);
        when(groups.lock(id)).thenReturn(body);
        when(groups.unlock(id)).thenReturn(body);

        mvc.perform(get("/groups")).andExpect(jsonPath("$.content[0].name").value("Ops"));
        mvc.perform(get("/groups/all")).andExpect(jsonPath("$[0].root").value(false));
        mvc.perform(get("/groups/" + id)).andExpect(jsonPath("$.description").value("desk"));
        mvc.perform(get("/groups/" + id + "/members")).andExpect(jsonPath("$[0].username").value("ada"));
        mvc.perform(post("/groups").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Ops\",\"description\":\"desk\",\"permissions\":[\"USER_LIST\"]}")).andExpect(status().isOk());
        mvc.perform(put("/groups/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Ops\",\"permissions\":[]}")).andExpect(status().isOk());
        mvc.perform(patch("/groups/" + id + "/lock")).andExpect(status().isOk());
        mvc.perform(patch("/groups/" + id + "/unlock")).andExpect(status().isOk());
        mvc.perform(delete("/groups/" + id)).andExpect(status().isNoContent());
        verify(groups).delete(id);
    }

    @Test
    void tenantRoutesDelegateIncludingPublicBranding() throws Exception {
        TenantService tenants = mock(TenantService.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantController(tenants)).build();
        UUID id = UUID.randomUUID();
        TenantResponse body = tenant(id);
        when(tenants.publicBranding("acme")).thenReturn(new PublicTenantResponse("Acme", "forest", "leaf"));
        when(tenants.list(0, 20, "ac")).thenReturn(new PageResponse<>(List.of(body), 0, 20, 1, 1));
        when(tenants.all()).thenReturn(List.of(body));
        when(tenants.get(id)).thenReturn(body);
        when(tenants.create(org.mockito.ArgumentMatchers.any())).thenReturn(body);
        when(tenants.update(org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.any())).thenReturn(body);
        when(tenants.lock(id)).thenReturn(body);
        when(tenants.unlock(id)).thenReturn(body);

        mvc.perform(get("/tenants/public/branding").param("tenant", "acme"))
                .andExpect(jsonPath("$.appName").value("Acme"))
                .andExpect(jsonPath("$.paletteId").value("forest"))
                .andExpect(jsonPath("$.iconId").value("leaf"));
        mvc.perform(get("/tenants").param("q", "ac")).andExpect(jsonPath("$.content[0].key").value("acme"));
        mvc.perform(get("/tenants/all")).andExpect(jsonPath("$[0].smtpPasswordSet").value(false));
        mvc.perform(get("/tenants/" + id)).andExpect(jsonPath("$.name").value("Acme"));
        mvc.perform(post("/tenants").contentType(MediaType.APPLICATION_JSON).content(tenantJson())).andExpect(status().isOk());
        mvc.perform(put("/tenants/" + id).contentType(MediaType.APPLICATION_JSON).content(tenantJson())).andExpect(status().isOk());
        mvc.perform(patch("/tenants/" + id + "/lock")).andExpect(status().isOk());
        mvc.perform(patch("/tenants/" + id + "/unlock")).andExpect(status().isOk());
        mvc.perform(delete("/tenants/" + id)).andExpect(status().isNoContent());
        verify(tenants).delete(id);
    }

    @Test
    void meAndJwksRoutesDelegate() throws Exception {
        MeService me = mock(MeService.class);
        SigningKeyProvider keys = mock(SigningKeyProvider.class);
        MockMvc people = MockMvcBuilders.standaloneSetup(new MeController(me)).build();
        UUID id = UUID.randomUUID();
        Me body = new Me(id, "ada", "Ada", "ada@example.com", null, "en", null, false, List.of(), List.of(new GroupRef(id, "Ops")),
                new MeTenant(id, "default", "Default", "Olympus", "olympus", "olympus", false, null, null, null), 0, null, null);
        when(me.current()).thenReturn(body);
        when(me.update(org.mockito.ArgumentMatchers.any())).thenReturn(body);
        when(keys.jwks()).thenReturn(Map.of("keys", List.of()));

        people.perform(get("/me")).andExpect(jsonPath("$.username").value("ada")).andExpect(jsonPath("$.groups[0].name").value("Ops"));
        people.perform(put("/me").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Ada\",\"email\":\"ada@example.com\"}")).andExpect(status().isOk());
        people.perform(post("/me/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"old\",\"newPassword\":\"long-enough\"}")).andExpect(status().isNoContent());
        verify(me).changePassword("old", "long-enough");

        MockMvc jwks = MockMvcBuilders.standaloneSetup(new JwksController(keys)).build();
        jwks.perform(get("/.well-known/jwks.json")).andExpect(status().isOk()).andExpect(jsonPath("$.keys").isArray());
    }

    private static UserResponse user(UUID id) {
        return new UserResponse(id, "ada", "Ada", "ada@example.com", null, "en", "ACTIVE", false, false, id, "default",
                "Default", List.of(), List.of(), List.of(), List.of(), null, 0, null, null, null, null, null, null, List.of(),
                List.of());
    }

    private static TenantResponse tenant(UUID id) {
        return new TenantResponse(id, "acme", "Acme", "Acme", "forest", "leaf", "ACTIVE", false, null, null, null, false,
                false, null, null, null, null, false, true, 1, null, null, "ACTIVE", null, null, null, 0, 0, false);
    }

    private static String userJson() {
        return "{\"username\":\"ada\",\"name\":\"Ada\",\"email\":\"ada@example.com\",\"password\":\"long-enough\"}";
    }

    private static String updateJson() {
        return "{\"name\":\"Ada\",\"email\":\"ada@example.com\",\"groupIds\":[],\"permissions\":[]}";
    }

    private static String tenantJson() {
        return "{\"key\":\"acme\",\"name\":\"Acme\"}";
    }
}
