package net.bombonato.olympus.example;

import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.TENANT_A;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.USER_ADA;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.token;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import net.bombonato.olympus.sdk.platform.PlatformClient;
import net.bombonato.olympus.sdk.platform.TenantInfo;
import net.bombonato.olympus.sdk.platform.UserProfile;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExampleModuleWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PlatformClient platform;

    @Test
    void manifestIsPublicAndMatchesTheContract() throws Exception {
        mockMvc.perform(get("/.well-known/module-manifest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.key").value("example"))
                .andExpect(jsonPath("$.name").value("Example Tasks"))
                .andExpect(jsonPath("$.version").value("1.0.0"))
                .andExpect(jsonPath("$.description").value("Demo plugin"))
                .andExpect(jsonPath("$.routePrefix").value("example"))
                .andExpect(jsonPath("$.healthPath").value("/actuator/health"))
                .andExpect(jsonPath("$.ui.url").value("/api/modules/example/ui/index.html"))
                .andExpect(jsonPath("$.ui.icon").value("checklist"))
                .andExpect(jsonPath("$.menu[0].label").value("Tasks"))
                .andExpect(jsonPath("$.menu[0].labelKey").value("menu.tasks"))
                .andExpect(jsonPath("$.menu[0].path").value("tasks"))
                .andExpect(jsonPath("$.menu[0].icon").value("list-check"))
                .andExpect(jsonPath("$.menu[0].permission").value("EXAMPLE_TASK_READ"))
                .andExpect(jsonPath("$.menu[1].label").value("About"))
                .andExpect(jsonPath("$.menu[1].labelKey").value("menu.about"))
                .andExpect(jsonPath("$.menu[1].path").value("about"))
                .andExpect(jsonPath("$.menu[1].icon").value("info-circle"))
                .andExpect(jsonPath("$.menu[1].permission").value(nullValue()))
                .andExpect(jsonPath("$.permissions[0].key").value("EXAMPLE_TASK_READ"))
                .andExpect(jsonPath("$.permissions[0].description").value("Read tasks"))
                .andExpect(jsonPath("$.permissions[1].key").value("EXAMPLE_TASK_WRITE"))
                .andExpect(jsonPath("$.permissions[1].description").value("Create and update tasks"))
                .andExpect(jsonPath("$.permissions[2].key").value("EXAMPLE_TASK_DELETE"))
                .andExpect(jsonPath("$.permissions[2].description").value("Delete tasks"))
                .andExpect(jsonPath("$.publicPaths[0]").value("/ui/**"))
                .andExpect(jsonPath("$.publicPaths[1]").value("/.well-known/**"))
                .andExpect(jsonPath("$.publicPaths[2]").value("/actuator/health"))
                .andExpect(jsonPath("$.i18n.en.menu.tasks").value("Tasks"))
                .andExpect(jsonPath("$.i18n.en.menu.about").value("About"))
                .andExpect(jsonPath("$.i18n['pt-BR'].menu.tasks").value("Tarefas"))
                .andExpect(jsonPath("$.i18n['pt-BR'].menu.about").value("Sobre"))
                .andExpect(jsonPath("$.capabilities[0]").value("backup"))
                .andExpect(jsonPath("$.backup.exportPath").value("/internal/olympus/backup/export"))
                .andExpect(jsonPath("$.backup.importPath").value("/internal/olympus/backup/import"));
    }

    @Test
    void uiCanBeFramedBySameOriginHost() throws Exception {
        mockMvc.perform(get("/ui/index.html"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
                .andExpect(header().string("Content-Security-Policy", "frame-ancestors 'self'"));
    }

    @Test
    void postTaskRequiresAToken() throws Exception {
        mockMvc.perform(post("/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Buy milk\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("Authentication required"));
    }

    @Test
    void readingRequiresThePermission() throws Exception {
        mockMvc.perform(get("/tasks").with(token(TENANT_A, false)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));
        mockMvc.perform(get("/whoami").with(token(TENANT_A, false))).andExpect(status().isForbidden());
    }

    @Test
    void postTaskIsForbiddenWithoutWritePermission() throws Exception {
        mockMvc.perform(post("/tasks")
                        .with(token(TENANT_A, false, "EXAMPLE_TASK_READ"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Buy milk\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.detail").value("Access denied"));
    }

    @Test
    void postTaskIsCreatedWithWritePermission() throws Exception {
        mockMvc.perform(post("/tasks")
                        .with(token(TENANT_A, false, "EXAMPLE_TASK_WRITE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Buy milk\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Buy milk"))
                .andExpect(jsonPath("$.done").value(false))
                .andExpect(jsonPath("$.createdBy").value("ada"))
                .andExpect(jsonPath("$.createdById").value(USER_ADA.toString()));
    }

    @Test
    void blankTitleIsRejected() throws Exception {
        mockMvc.perform(post("/tasks")
                        .with(token(TENANT_A, false, "EXAMPLE_TASK_WRITE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());
    }

    @Test
    void rootBypassesTheWritePermission() throws Exception {
        mockMvc.perform(post("/tasks")
                        .with(token(TENANT_A, true))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Root task\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Root task"))
                .andExpect(jsonPath("$.createdBy").value("ada"));
    }

    @Test
    void whoamiEchoesTheToken() throws Exception {
        mockMvc.perform(get("/whoami").with(token(TENANT_A, true, "EXAMPLE_TASK_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("ada"))
                .andExpect(jsonPath("$.tenant").value("tenant-a"))
                .andExpect(jsonPath("$.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.root").value(true))
                .andExpect(jsonPath("$.perms[0]").value("EXAMPLE_TASK_READ"));
    }

    @Test
    void contextComesFromThePlatformClient() throws Exception {
        TenantInfo tenant = new TenantInfo(TENANT_A, "tenant-a", "Tenant A", "Olympus", "olympus");
        when(platform.currentTenant()).thenReturn(tenant);
        when(platform.currentUser()).thenReturn(new UserProfile(UUID.randomUUID(), "ada", "Ada", "ada@x.io", "pt-BR",
                null, false, List.of("EXAMPLE_TASK_READ"), List.of("Staff"), tenant));

        mockMvc.perform(get("/context").with(token(TENANT_A, false, "EXAMPLE_TASK_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenant.name").value("Tenant A"))
                .andExpect(jsonPath("$.user.locale").value("pt-BR"));
    }
}
