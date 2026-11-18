package net.bombonato.olympus.example.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.sdk.tenant.TenantContext;

/** Tenant isolation is absolute: another tenant (root included) cannot list, read, change or delete a task. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaskTenantIsolationTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-0000-0000-0000-0000000000a1");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-0000-0000-0000-0000000000b1");
    private static final UUID ADA = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final String[] ALL = {"EXAMPLE_TASK_READ", "EXAMPLE_TASK_WRITE", "EXAMPLE_TASK_DELETE"};

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TaskRepository tasks;

    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void clean() {
        TenantContext.runAs(TENANT_A, tasks::deleteAllInBatch);
        TenantContext.runAs(TENANT_B, tasks::deleteAllInBatch);
    }

    @Test
    void anotherTenantCannotSeeOrTouchTheTask() throws Exception {
        UUID id = create(user(ADA, TENANT_A, false, ALL), "A's secret");

        for (JwtRequestPostProcessor intruder : List.of(user(BOB, TENANT_B, false, ALL), user(BOB, TENANT_B, true))) {
            String listed = mvc.perform(get("/tasks").with(intruder))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(listed).isEqualTo("[]");
            mvc.perform(patch("/tasks/" + id + "/toggle").with(intruder)).andExpect(status().isNotFound());
            mvc.perform(delete("/tasks/" + id).with(intruder)).andExpect(status().isNotFound());
        }

        mvc.perform(get("/tasks").with(user(ADA, TENANT_A, false, ALL)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("A's secret"))
                .andExpect(jsonPath("$[0].done").value(false));
        assertThat(TenantContext.callAs(TENANT_A, () -> tasks.existsById(id))).isTrue();
    }

    @Test
    void rootSeesOnlyTheTenantItIsSignedInto() throws Exception {
        create(user(ADA, TENANT_A, false, ALL), "in A");
        create(user(BOB, TENANT_B, false, ALL), "in B");

        mvc.perform(get("/tasks").with(user(UUID.randomUUID(), TENANT_B, true)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("in B"));
    }

    @Test
    void mineNarrowsToTheCallersOwnTasksWithinTheTenant() throws Exception {
        UUID carol = UUID.randomUUID();
        create(user(ADA, TENANT_A, false, ALL), "ada's");
        create(user(carol, TENANT_A, false, ALL), "carol's");

        mvc.perform(get("/tasks").with(user(ADA, TENANT_A, false, ALL)))
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/tasks").param("mine", "true").with(user(ADA, TENANT_A, false, ALL)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("ada's"));
    }

    @Test
    void sameTenantCanToggleAndDelete() throws Exception {
        UUID id = create(user(ADA, TENANT_A, false, ALL), "work");
        mvc.perform(patch("/tasks/" + id + "/toggle").with(user(ADA, TENANT_A, false, ALL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.done").value(true));
        mvc.perform(delete("/tasks/" + id).with(user(ADA, TENANT_A, false, ALL))).andExpect(status().isNoContent());
        assertThat(TenantContext.callAs(TENANT_A, () -> tasks.existsById(id))).isFalse();
    }

    private UUID create(JwtRequestPostProcessor token, String title) throws Exception {
        String body = mvc.perform(post("/tasks").with(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asText());
    }

    private static JwtRequestPostProcessor user(UUID user, UUID tenant, boolean root, String... perms) {
        return jwt().jwt(b -> b.subject(user.toString())
                .claim("username", user.equals(ADA) ? "ada" : "user-" + user.toString().substring(0, 4))
                .claim("tenant", tenant.equals(TENANT_A) ? "tenant-a" : "tenant-b")
                .claim("tid", tenant.toString())
                .claim("root", root)
                .claim("perms", List.of(perms)));
    }
}
