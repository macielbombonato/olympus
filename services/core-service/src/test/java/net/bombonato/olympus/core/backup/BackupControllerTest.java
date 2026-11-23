package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.InternalKeyFilter;
import net.bombonato.olympus.common.security.OlympusAuthentication;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.common.web.ProblemAdvice;
import net.bombonato.olympus.core.TestPrincipals;
import net.bombonato.olympus.core.backup.BackupApi.JobStatus;
import net.bombonato.olympus.core.backup.BackupApi.JobType;

@WebMvcTest(
        controllers = {BackupController.class, InternalBackupsController.class},
        properties = {"olympus.internal-key=test-internal-key", "olympus.public-get-paths=/backups/*/download"})
@ImportAutoConfiguration(OlympusSecurityAutoConfiguration.class)
@Import(ProblemAdvice.class)
class BackupControllerTest {

    static final String EXPORT = "BACKUP_EXPORT";
    static final String IMPORT = "BACKUP_IMPORT";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    BackupService backups;
    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    AuditPublisher auditPublisher;

    @TempDir
    Path dir;

    private final UUID userId = UUID.randomUUID();

    private RequestPostProcessor as(boolean root, String... perms) {
        OlympusPrincipal p = TestPrincipals.of(userId, "acme", root, perms);
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject(userId.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        return authentication(new OlympusAuthentication(p, jwt, List.of()));
    }

    private RequestPostProcessor as(String... perms) {
        return as(false, perms);
    }

    private static BackupApi.Job job(JobType type, JobStatus status) {
        return new BackupApi.Job("job-1", type, status, Instant.now(), null, null, "ada", 0, null, List.of(), null,
                null, null, null);
    }

    private BackupStorage.Stored stored() throws Exception {
        Path file = Files.writeString(dir.resolve("b.zip"), "zip-bytes");
        BackupApi.BackupFile meta = new BackupApi.BackupFile("olympus-backup-20261121T120000Z-abcdef",
                "olympus-backup-20261121T120000Z-abcdef.zip", 9, Instant.now(), "ada", false, "1", 1, true, List.of(),
                List.of(), List.of());
        return new BackupStorage.Stored(meta, file);
    }

    @Test
    void readEndpointsAcceptEitherPermission() throws Exception {
        when(backups.overview()).thenReturn(new BackupApi.Overview(10, 10, 30, 12, false, List.of(), null, null));
        when(backups.list()).thenReturn(List.of());
        when(backups.jobs()).thenReturn(List.of(job(JobType.EXPORT, JobStatus.RUNNING)));
        when(backups.job("job-1")).thenReturn(job(JobType.EXPORT, JobStatus.RUNNING));

        mvc.perform(get("/backups/overview").with(as(EXPORT))).andExpect(status().isOk())
                .andExpect(jsonPath("$.minPasswordLength").value(12));
        mvc.perform(get("/backups").with(as(IMPORT))).andExpect(status().isOk());
        mvc.perform(get("/backups/jobs").with(as(IMPORT))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("RUNNING"));
        mvc.perform(get("/backups/jobs/job-1").with(as(true))).andExpect(status().isOk());
        mvc.perform(get("/backups").with(as("USER_LIST"))).andExpect(status().isForbidden());
        mvc.perform(get("/backups")).andExpect(status().isUnauthorized());
    }

    @Test
    void exportNeedsTheExportPermission() throws Exception {
        when(backups.startExport(any(), any())).thenReturn(job(JobType.EXPORT, JobStatus.QUEUED));

        mvc.perform(post("/backups").with(as(EXPORT)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"a long password\",\"includeFiles\":false}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value("job-1"));
        mvc.perform(post("/backups").with(as(EXPORT))).andExpect(status().isAccepted());
        mvc.perform(post("/backups").with(as(IMPORT))).andExpect(status().isForbidden());

        ArgumentCaptor<BackupApi.ExportRequest> request = ArgumentCaptor.forClass(BackupApi.ExportRequest.class);
        ArgumentCaptor<BackupService.Actor> actor = ArgumentCaptor.forClass(BackupService.Actor.class);
        verify(backups, times(2)).startExport(request.capture(), actor.capture());
        assertThat(request.getAllValues().get(0).files()).isFalse();
        assertThat(request.getAllValues().get(0).toString()).doesNotContain("a long password");
        assertThat(request.getAllValues().get(1).modules()).isTrue();
        assertThat(actor.getValue()).isEqualTo(new BackupService.Actor(userId.toString(), "ada", "acme"));
    }

    @Test
    void downloadUsesASingleUseTicketInsteadOfTheBearerToken() throws Exception {
        BackupStorage.Stored stored = stored();
        String id = stored.meta().id();
        when(backups.ticket(eq(id), any())).thenReturn(new BackupApi.DownloadTicket("/api/core/backups/x", Instant.now()));
        when(backups.redeem(id, "good")).thenReturn(stored);
        when(backups.redeem(id, "bad")).thenThrow(ApiException.forbidden("The download link is invalid or expired"));

        mvc.perform(post("/backups/{id}/download-ticket", id).with(as(EXPORT))).andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/api/core/backups/x"));
        mvc.perform(post("/backups/{id}/download-ticket", id).with(as(IMPORT))).andExpect(status().isForbidden());
        mvc.perform(get("/backups/{id}/download", id).param("ticket", "good")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"olympus-backup-20261121T120000Z-abcdef.zip\""))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(header().longValue("Content-Length", 9));
        mvc.perform(get("/backups/{id}/download", id).param("ticket", "bad")).andExpect(status().isForbidden());
        mvc.perform(delete("/backups/{id}/download", id)).andExpect(status().isUnauthorized());
    }

    @Test
    void deleteNeedsTheExportPermission() throws Exception {
        mvc.perform(delete("/backups/{id}", "b1").with(as(EXPORT))).andExpect(status().isNoContent());
        mvc.perform(delete("/backups/{id}", "b1").with(as(IMPORT))).andExpect(status().isForbidden());
        verify(backups).delete(eq("b1"), any());
    }

    @Test
    void uploadIsARawStreamWithAnEncodedFileName() throws Exception {
        when(backups.upload(any(), any(), anyLong(), any()))
                .thenReturn(new BackupApi.Upload("u1", "backup final.zip", 3, false, Instant.now()));

        mvc.perform(post("/backups/uploads").with(as(IMPORT)).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(BackupController.FILE_NAME_HEADER, "backup%20final.zip").content(new byte[] {1, 2, 3}))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.uploadId").value("u1"));
        mvc.perform(post("/backups/uploads").with(as(EXPORT)).content(new byte[] {1}))
                .andExpect(status().isForbidden());

        verify(backups).upload(any(), eq("backup final.zip"), eq(3L), any());
        assertThat(BackupController.decode(null)).isNull();
        assertThat(BackupController.decode("%zz")).isNull();
    }

    @Test
    void oversizedUploadsBusyJobsAndRateLimitsMapToTheirStatus() throws Exception {
        when(backups.upload(any(), any(), anyLong(), any()))
                .thenThrow(new BackupException(BackupErrorCode.TOO_LARGE, "Backup file exceeds the upload limit"));
        when(backups.startRestore(any(), any()))
                .thenThrow(new BackupException(BackupErrorCode.BUSY, "busy"))
                .thenThrow(new BackupJobs.RateLimitedException());

        mvc.perform(post("/backups/uploads").with(as(IMPORT)).content(new byte[] {1}))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("TOO_LARGE"));
        mvc.perform(post("/backups/restore").with(as(IMPORT)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"UPLOAD\",\"id\":\"u1\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BUSY"));
        mvc.perform(post("/backups/restore").with(as(IMPORT)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"UPLOAD\",\"id\":\"u1\"}"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void restoreNeedsTheImportPermission() throws Exception {
        when(backups.startRestore(any(), any())).thenReturn(job(JobType.RESTORE, JobStatus.QUEUED));

        mvc.perform(post("/backups/restore").with(as(IMPORT)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"source\":\"STORED\",\"id\":\"b1\",\"dryRun\":false,\"confirmation\":\"RESTORE\","
                        + "\"password\":\"secret password\"}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.type").value("RESTORE"));
        mvc.perform(post("/backups/restore").with(as(EXPORT)).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isForbidden());
        mvc.perform(delete("/backups/uploads/{id}", "u1").with(as(IMPORT))).andExpect(status().isNoContent());

        ArgumentCaptor<BackupApi.RestoreRequest> request = ArgumentCaptor.forClass(BackupApi.RestoreRequest.class);
        verify(backups).startRestore(request.capture(), any());
        assertThat(request.getValue().simulate()).isFalse();
        assertThat(request.getValue().toString()).doesNotContain("secret password");
        verify(backups).deleteUpload("u1");
    }

    @Test
    void internalEndpointsNeedTheInternalKey() throws Exception {
        when(backups.exportNow(any())).thenReturn(job(JobType.EXPORT, JobStatus.SUCCEEDED))
                .thenReturn(job(JobType.EXPORT, JobStatus.FAILED))
                .thenThrow(new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, "auth is unreachable"))
                .thenThrow(new BackupJobs.RateLimitedException());
        BackupStorage.Stored stored = stored();
        when(backups.automationDownload("b1")).thenReturn(stored);

        mvc.perform(post("/internal/backups")).andExpect(status().isForbidden());
        mvc.perform(post("/internal/backups").header(InternalKeyFilter.HEADER, "wrong")).andExpect(status().isForbidden());
        mvc.perform(post("/internal/backups").header(InternalKeyFilter.HEADER, "test-internal-key"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"));
        mvc.perform(post("/internal/backups").header(InternalKeyFilter.HEADER, "test-internal-key")
                .contentType(MediaType.APPLICATION_JSON).content("{\"includeModules\":false}"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.status").value("FAILED"));
        mvc.perform(post("/internal/backups").header(InternalKeyFilter.HEADER, "test-internal-key"))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        mvc.perform(post("/internal/backups").header(InternalKeyFilter.HEADER, "test-internal-key"))
                .andExpect(status().isTooManyRequests());
        mvc.perform(get("/internal/backups/b1/download").header(InternalKeyFilter.HEADER, "test-internal-key"))
                .andExpect(status().isOk()).andExpect(header().longValue("Content-Length", 9));
    }

    @Test
    void everyErrorCodeHasAStatus() {
        for (BackupErrorCode code : BackupErrorCode.values()) {
            HttpStatus status = BackupController.status(code);
            assertThat(status.isError()).isTrue();
        }
        assertThat(BackupController.problem(new BackupException(BackupErrorCode.CHECKSUM_MISMATCH, "x")).getStatus())
                .isEqualTo(422);
        assertThat(BackupController.problem(new BackupException(BackupErrorCode.INTERNAL, "x")).getProperties())
                .containsEntry("code", "INTERNAL");
        verifyNoInteractions(backups);
    }
}
