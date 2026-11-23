package net.bombonato.olympus.example.task;

import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.TENANT_A;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.TENANT_B;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.USER_ADA;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.USER_BOB;
import static org.assertj.core.api.Assertions.assertThat;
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

import net.bombonato.olympus.sdk.testing.OlympusTestTokens;
import net.bombonato.olympus.sdk.testing.PrincipalClaims;
import net.bombonato.olympus.sdk.testing.TenantTestSupport;

/** Tenant isolation is absolute: another tenant (root included) cannot list, read, change or delete a task. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaskTenantIsolationTest {

    private static final String[] ALL = {"EXAMPLE_TASK_READ", "EXAMPLE_TASK_WRITE", "EXAMPLE_TASK_DELETE"};

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TaskRepository tasks;

    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void clean() {
        TenantTestSupport.asTenant(TENANT_A, tasks::deleteAllInBatch);
        TenantTestSupport.asTenant(TENANT_B, tasks::deleteAllInBatch);
    }

    @Test
    void anotherTenantCannotSeeOrTouchTheTask() throws Exception {
        UUID id = create(user(USER_ADA, TENANT_A, false, ALL), "A's secret");

        for (JwtRequestPostProcessor intruder : List.of(
                user(USER_BOB, TENANT_B, false, ALL),
                user(USER_BOB, TENANT_B, true))) {
            String listed = mvc.perform(get("/tasks").with(intruder))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(listed).isEqualTo("[]");
            mvc.perform(patch("/tasks/" + id + "/toggle").with(intruder)).andExpect(status().isNotFound());
            mvc.perform(delete("/tasks/" + id).with(intruder)).andExpect(status().isNotFound());
        }

        mvc.perform(get("/tasks").with(user(USER_ADA, TENANT_A, false, ALL)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("A's secret"))
                .andExpect(jsonPath("$[0].done").value(false));
        assertThat(TenantTestSupport.callAsTenant(TENANT_A, () -> tasks.existsById(id))).isTrue();
    }

    @Test
    void rootSeesOnlyTheTenantItIsSignedInto() throws Exception {
        create(user(USER_ADA, TENANT_A, false, ALL), "in A");
        create(user(USER_BOB, TENANT_B, false, ALL), "in B");

        mvc.perform(get("/tasks").with(user(UUID.randomUUID(), TENANT_B, true)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("in B"));
    }

    @Test
    void mineNarrowsToTheCallersOwnTasksWithinTheTenant() throws Exception {
        UUID carol = UUID.randomUUID();
        create(user(USER_ADA, TENANT_A, false, ALL), "ada's");
        create(user(carol, TENANT_A, false, ALL), "carol's");

        mvc.perform(get("/tasks").with(user(USER_ADA, TENANT_A, false, ALL)))
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/tasks").param("mine", "true").with(user(USER_ADA, TENANT_A, false, ALL)))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("ada's"));
    }

    @Test
    void sameTenantCanToggleAndDelete() throws Exception {
        UUID id = create(user(USER_ADA, TENANT_A, false, ALL), "work");
        mvc.perform(patch("/tasks/" + id + "/toggle").with(user(USER_ADA, TENANT_A, false, ALL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.done").value(true));
        mvc.perform(patch("/tasks/" + id + "/toggle").with(user(USER_ADA, TENANT_A, false, ALL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.done").value(false));
        mvc.perform(delete("/tasks/" + id).with(user(USER_ADA, TENANT_A, false, ALL))).andExpect(status().isNoContent());
        assertThat(TenantTestSupport.callAsTenant(TENANT_A, () -> tasks.existsById(id))).isFalse();
    }

    private UUID create(JwtRequestPostProcessor token, String title) throws Exception {
        String body = mvc.perform(post("/tasks").with(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asText());
    }

    private static JwtRequestPostProcessor user(UUID user, UUID tenant, boolean root, String... perms) {
        return OlympusTestTokens.token(PrincipalClaims.builder()
                .userId(user)
                .username(user.equals(USER_ADA) ? "ada" : "user-" + user.toString().substring(0, 4))
                .tenantId(tenant)
                .tenantKey(tenant.equals(TENANT_A) ? "tenant-a" : "tenant-b")
                .root(root)
                .permissions(perms)
                .build());
    }
}
