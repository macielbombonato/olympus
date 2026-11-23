package net.bombonato.olympus.example.backup;

import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.TENANT_A;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.TENANT_B;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.serviceToken;
import static net.bombonato.olympus.sdk.testing.OlympusTestTokens.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import net.bombonato.olympus.sdk.backup.BackupServiceToken;
import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.web.ApiProblem;

/** The module's side of the platform backup contract: all tenants out, all tenants back, only for the service token. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaskBackupTest {

    private static final String EXPORT = "/internal/olympus/backup/export";
    private static final String IMPORT = "/internal/olympus/backup/import";
    private static final OffsetDateTime WHEN = OffsetDateTime.of(2026, 11, 21, 12, 0, 0, 0, ZoneOffset.UTC);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ModuleManifest manifest;

    @BeforeEach
    void seed() {
        jdbc.update("delete from task");
        insert(UUID.fromString("00000000-0000-0000-0000-0000000000a1"), TENANT_A, "A's task", true);
        insert(UUID.fromString("00000000-0000-0000-0000-0000000000b1"), TENANT_B, "B's task", false);
    }

    private void insert(UUID id, UUID tenant, String title, boolean done) {
        jdbc.update("insert into task (id, tenant_id, title, done, created_at, created_by, created_by_name, updated_at,"
                + " updated_by) values (?, ?, ?, ?, ?, null, 'ada', ?, null)", id, tenant, title, done, WHEN, WHEN);
    }

    private String export() throws Exception {
        return mvc.perform(get(EXPORT).with(serviceToken(manifest.key(), BackupServiceToken.SCOPE_EXPORT)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private MockHttpServletRequestBuilder importRequest(String dump, boolean dryRun) {
        return post(IMPORT).param("dryRun", String.valueOf(dryRun))
                .with(serviceToken(manifest.key(), BackupServiceToken.SCOPE_IMPORT))
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .content(dump.getBytes(StandardCharsets.UTF_8));
    }

    private List<String> titles() {
        return jdbc.queryForList("select title from task order by title", String.class);
    }

    @Test
    void exportsEveryTenantAsNdjson() throws Exception {
        List<String> lines = export().lines().toList();

        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).contains("\"type\":\"header\"", "\"module\":\"" + manifest.key() + "\"",
                "\"schemaVersion\":\"1\"");
        assertThat(lines.get(1)).contains(TENANT_A.toString(), "A's task");
        assertThat(lines.get(2)).contains(TENANT_B.toString(), "B's task");
    }

    @Test
    void dryRunValidatesWithoutChangingAnything() throws Exception {
        String dump = export();
        jdbc.update("delete from task where tenant_id = ?", TENANT_B);

        mvc.perform(importRequest(dump, true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows").value(2))
                .andExpect(jsonPath("$.dryRun").value(true));

        assertThat(titles()).containsExactly("A's task");
    }

    @Test
    void restoreReplacesAllDataAndIsIdempotent() throws Exception {
        String dump = export();
        jdbc.update("delete from task");
        insert(UUID.randomUUID(), TENANT_A, "created after the backup", false);

        mvc.perform(importRequest(dump, false)).andExpect(status().isOk()).andExpect(jsonPath("$.rows").value(2));
        mvc.perform(importRequest(dump, false)).andExpect(status().isOk()).andExpect(jsonPath("$.rows").value(2));

        assertThat(titles()).containsExactly("A's task", "B's task");
        assertThat(jdbc.queryForObject("select done from task where title = 'A''s task'", Boolean.class)).isTrue();
        assertThat(export()).isEqualTo(dump);
    }

    @Test
    void onlyTheBackupServiceTokenOfThisModuleIsAccepted() throws Exception {
        mvc.perform(get(EXPORT)).andExpect(status().isUnauthorized());
        mvc.perform(get(EXPORT).with(token(TENANT_A, true))).andExpect(status().isForbidden());
        mvc.perform(get(EXPORT).with(serviceToken(manifest.key(), BackupServiceToken.SCOPE_IMPORT)))
                .andExpect(status().isForbidden());
        mvc.perform(get(EXPORT).with(serviceToken("another-module", BackupServiceToken.SCOPE_EXPORT)))
                .andExpect(status().isForbidden());
        mvc.perform(post(IMPORT).with(serviceToken(manifest.key(), BackupServiceToken.SCOPE_EXPORT))
                        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[0]))
                .andExpect(status().isForbidden());

        assertThat(titles()).hasSize(2);
    }

    @Test
    void refusesForeignNewerOrMalformedDumpsWithoutTouchingData() throws Exception {
        String header = "{\"type\":\"header\",\"module\":\"" + manifest.key() + "\",\"schemaVersion\":\"1\"}\n";

        mvc.perform(importRequest("", false)).andExpect(status().isUnprocessableEntity());
        mvc.perform(importRequest("{\"type\":\"header\",\"module\":\"other\",\"schemaVersion\":\"1\"}\n", false))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(importRequest("{\"type\":\"row\",\"module\":\"" + manifest.key() + "\"}\n", false))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(importRequest(header.replace("\"1\"", "\"99\""), false))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Backup schema 99 is newer than 1"));
        mvc.perform(importRequest(header.replace("\"1\"", "\"not-a-version\""), false))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(importRequest("not json\n", false)).andExpect(status().isUnprocessableEntity());
        mvc.perform(importRequest(header + "\n{\"title\":\"no id\"}\n", false))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Invalid task row 1"));
        mvc.perform(importRequest(header + "{broken\n", false))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Malformed backup line for TaskRow"));

        assertThat(titles()).containsExactly("A's task", "B's task");
    }

    @Test
    void headerWithoutVersionIsAcceptedAndEmptyDumpEmptiesTheModule() throws Exception {
        mvc.perform(importRequest("{\"type\":\"header\",\"module\":\"" + manifest.key() + "\"}\n", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows").value(0));

        assertThat(titles()).isEmpty();
        assertThat(TaskBackup.isNewer(" ", "1")).isFalse();
        assertThatThrownBy(() -> TaskBackup.isNewer("x.y", "1")).isInstanceOf(ApiProblem.class);
    }
}
