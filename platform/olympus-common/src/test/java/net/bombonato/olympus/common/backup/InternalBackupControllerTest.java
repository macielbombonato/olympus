package net.bombonato.olympus.common.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;

import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.OlympusClaims;

class InternalBackupControllerTest {

    private final ServiceBackupEngine engine = mock(ServiceBackupEngine.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new InternalBackupController(engine)).build();

    @Test
    void infoDescribesTheService() throws Exception {
        when(engine.info()).thenReturn(new ServiceBackupInfo("auth", "3", List.of("tenant")));
        mvc.perform(get("/internal/backup/info")).andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value("3"))
                .andExpect(jsonPath("$.tables[0]").value("tenant"));
    }

    @Test
    void exportStreamsNdjson() throws Exception {
        doAnswer(inv -> {
            inv.<OutputStream>getArgument(0).write("{\"type\":\"end\"}\n".getBytes(StandardCharsets.UTF_8));
            return new ServiceBackupInfo("auth", "3", List.of());
        }).when(engine).export(any());

        mvc.perform(get("/internal/backup/export")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(InternalBackupController.NDJSON))
                .andExpect(content().string("{\"type\":\"end\"}\n"));
    }

    @Test
    void importDefaultsToADryRun() throws Exception {
        ServiceImportReport report = new ServiceImportReport("auth", "3", "3", false, 2, List.of(), List.of("w"));
        when(engine.importDump(any(), eq(true))).thenReturn(report);
        when(engine.importDump(any(), eq(false))).thenReturn(new ServiceImportReport("auth", "3", "3", true, 2,
                List.of(new ServiceImportReport.TableReport("tenant", 2, List.of())), List.of()));

        mvc.perform(post("/internal/backup/import").content("x")).andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false));
        mvc.perform(post("/internal/backup/import").param("dryRun", "false").content("x"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.applied").value(true));
    }

    @Test
    void failuresBecomeProblemsWithACode() throws Exception {
        when(engine.service()).thenReturn("auth");
        when(engine.importDump(any(), eq(true)))
                .thenThrow(new BackupException(BackupErrorCode.SCHEMA_TOO_NEW, "too new"))
                .thenThrow(new BackupException(BackupErrorCode.INTERNAL, "broken"));

        mvc.perform(post("/internal/backup/import").content("x")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SCHEMA_TOO_NEW"))
                .andExpect(jsonPath("$.detail").value("too new"));
        mvc.perform(post("/internal/backup/import").content("x")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL"));
    }

    @Test
    void autoConfigurationNeedsABackupTablesBean() {
        WebApplicationContextRunner runner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(BackupAutoConfiguration.class))
                .withBean(DataSource.class, () -> mock(DataSource.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));

        runner.run(context -> assertThat(context).doesNotHaveBean(InternalBackupController.class));
        runner.withBean(BackupTables.class, () -> BackupTables.of("core", "audit_event"))
                .withBean(BackupHooks.class, () -> new BackupHooks() { })
                .run(context -> {
                    assertThat(context).hasSingleBean(InternalBackupController.class);
                    assertThat(context).hasSingleBean(JdbcBackupDatabase.class);
                    assertThat(context.getBean(ServiceBackupEngine.class).service()).isEqualTo("core");
                });
    }

    @Test
    void platformTokenValidatorRejectsServiceTokens() {
        OAuth2TokenValidator<Jwt> validator = OlympusSecurityAutoConfiguration.tokenValidator("olympus");
        Jwt.Builder base = Jwt.withTokenValue("t").header("alg", "RS256").issuer("olympus")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));

        assertThat(validator.validate(base.build()).hasErrors()).isFalse();
        assertThat(validator.validate(base.claim(OlympusClaims.SERVICE, "olympus-backup").build()).hasErrors())
                .isTrue();
    }
}
