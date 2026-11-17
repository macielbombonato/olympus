package net.bombonato.olympus.example;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;

import net.bombonato.olympus.example.config.SecurityConfig;
import net.bombonato.olympus.example.manifest.ManifestController;
import net.bombonato.olympus.example.security.ExamplePermissionChecker;
import net.bombonato.olympus.example.task.TaskController;
import net.bombonato.olympus.example.task.TaskStore;
import net.bombonato.olympus.example.task.WhoAmIController;

@WebMvcTest(controllers = {TaskController.class, ManifestController.class, WhoAmIController.class})
@Import({SecurityConfig.class, ExamplePermissionChecker.class, TaskStore.class})
class ExampleModuleWebTest {

    @Autowired
    private MockMvc mockMvc;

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
                .andExpect(jsonPath("$.i18n['pt-BR'].menu.about").value("Sobre"));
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
    void postTaskIsForbiddenWithoutWritePermission() throws Exception {
        mockMvc.perform(post("/tasks")
                        .with(token("tenant-denied", false, "EXAMPLE_TASK_READ"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Buy milk\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.detail").value("Access denied"));
    }

    @Test
    void postTaskIsCreatedWithWritePermission() throws Exception {
        mockMvc.perform(post("/tasks")
                        .with(token("tenant-write", false, "EXAMPLE_TASK_WRITE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Buy milk\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Buy milk"))
                .andExpect(jsonPath("$.done").value(false))
                .andExpect(jsonPath("$.createdBy").value("ada"));
    }

    @Test
    void rootBypassesTheWritePermission() throws Exception {
        mockMvc.perform(post("/tasks")
                        .with(token("tenant-root", true))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Root task\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Root task"))
                .andExpect(jsonPath("$.createdBy").value("ada"));
    }

    @Test
    void whoamiEchoesTheToken() throws Exception {
        mockMvc.perform(get("/whoami").with(token("default", true, "EXAMPLE_TASK_READ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("ada"))
                .andExpect(jsonPath("$.tenant").value("default"))
                .andExpect(jsonPath("$.root").value(true))
                .andExpect(jsonPath("$.perms[0]").value("EXAMPLE_TASK_READ"));
    }

    private static JwtRequestPostProcessor token(String tenant, boolean root, String... perms) {
        return jwt().jwt(builder -> builder
                .claim("username", "ada")
                .claim("tenant", tenant)
                .claim("root", root)
                .claim("perms", List.of(perms)));
    }
}
