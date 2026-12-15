package net.bombonato.olympus.registry.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.ContainerStateDto;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerJobAck;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerLastJob;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerLogsPayload;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerModuleState;
import net.bombonato.olympus.registry.deploy.DeployDtos.GitDeployRequest;
import net.bombonato.olympus.registry.deploy.DeployDtos.UpdateDeployRequest;
import net.bombonato.olympus.registry.domain.ModuleRepository;
import net.bombonato.olympus.registry.service.ModuleService;

class ModuleDeploymentServiceTest {

    private final ModuleDeploymentRepository repo = mock(ModuleDeploymentRepository.class);
    private final DeployerClient client = mock(DeployerClient.class);
    private final ModuleService moduleService = mock(ModuleService.class);
    private final ModuleRepository modules = mock(ModuleRepository.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final ModuleDeploymentService service = new ModuleDeploymentService(
            repo, client, moduleService, modules, audit, new ObjectMapper());

    @BeforeEach
    void setUp() {
        when(repo.saveAndFlush(any())).thenAnswer(inv -> {
            ModuleDeploymentEntity e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(UUID.randomUUID());
            }
            return e;
        });
    }

    @Test
    void statusReportsDisabledOrHealth() {
        when(client.isEnabled()).thenReturn(false);
        assertThat(service.status().enabled()).isFalse();

        when(client.isEnabled()).thenReturn(true);
        when(client.isHealthy()).thenReturn(true);
        assertThat(service.status().reachable()).isTrue();
    }

    @Test
    void deployGitPersistsMetadataAndAuditsWithoutTokens() {
        when(repo.findBySlug("kso-fy27")).thenReturn(Optional.empty());
        when(client.deployGit(eq("kso-fy27"), eq("https://github.com/org/kso.git"), eq("main"),
                eq("secret-git-tok"), eq("secret-gh-tok"), eq("http://kso-fy27-module:8092")))
                .thenReturn(new DeployerJobAck("job-1", "kso-fy27", "INSTALL", "RUNNING"));

        var resp = service.deployGit(new GitDeployRequest("kso-fy27", "https://github.com/org/kso.git",
                "main", "secret-git-tok", "secret-gh-tok", "http://kso-fy27-module:8092"));

        assertThat(resp.status()).isEqualTo(DeploymentStatus.INSTALLING);
        assertThat(resp.sourceType()).isEqualTo(DeploymentSourceType.GIT);
        assertThat(resp.lastJobId()).isEqualTo("job-1");

        ArgumentCaptor<String> auditJson = ArgumentCaptor.forClass(String.class);
        verify(audit).record(eq("registry-service"), eq("ModuleDeployment"), any(), eq("INSTALL"), auditJson.capture());
        assertThat(auditJson.getValue()).doesNotContain("secret-git-tok").doesNotContain("secret-gh-tok");
    }

    @Test
    void deployZipValidatesArchiveAndUpdates() {
        MockMultipartFile bad = new MockMultipartFile("file", "bad.txt", "text/plain", "hello".getBytes());
        assertThatThrownBy(() -> service.deployZip("demo", bad, null, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("valid ZIP");

        byte[] zipBytes = new byte[] { 0x50, 0x4b, 0x03, 0x04, 0x00 };
        MockMultipartFile good = new MockMultipartFile("file", "../dir/demo-mod.zip", "application/zip", zipBytes);
        when(repo.findBySlug("demo")).thenReturn(Optional.empty());
        when(client.deployZip("demo", zipBytes, "gh-tok", null))
                .thenReturn(new DeployerJobAck("job-zip", "demo", "INSTALL", "RUNNING"));

        var resp = service.deployZip("demo", good, "gh-tok", null);
        assertThat(resp.sourceType()).isEqualTo(DeploymentSourceType.ZIP);
        assertThat(resp.archiveName()).isEqualTo("demo-mod.zip");
    }

    @Test
    void listMergesLiveDeployerStateAndBaseUrl() {
        ModuleDeploymentEntity e = entity("kso-fy27", DeploymentSourceType.GIT, DeploymentStatus.INSTALLING);
        when(repo.findAllByOrderBySlugAsc()).thenReturn(List.of(e));
        when(client.isEnabled()).thenReturn(true);
        DeployerModuleState state = new DeployerModuleState("kso-fy27", true, "RUNNING",
                List.of(new ContainerStateDto("kso-fy27-module", "kso-fy27-module", "running", "healthy")),
                new DeployerLastJob("job-1", "INSTALL", "SUCCEEDED", "t1", "t2", "http://kso-fy27-module:8092", null));
        when(client.listModules()).thenReturn(List.of(state));

        var list = service.list();
        assertThat(list).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo(DeploymentStatus.RUNNING);
            assertThat(r.baseUrl()).isEqualTo("http://kso-fy27-module:8092");
            assertThat(r.containers()).hasSize(1);
        });
    }

    @Test
    void updateStartStopLogsAndUninstallLifecycle() {
        ModuleDeploymentEntity e = entity("kso-fy27", DeploymentSourceType.GIT, DeploymentStatus.RUNNING);
        e.setGitUrl("https://github.com/org/kso.git");
        UUID linkedModuleId = UUID.randomUUID();
        e.setModuleId(linkedModuleId);
        when(repo.findBySlug("kso-fy27")).thenReturn(Optional.of(e));

        when(client.deployGit("kso-fy27", "https://github.com/org/kso.git", "v2", null, null, null))
                .thenReturn(new DeployerJobAck("job-2", "kso-fy27", "UPDATE", "RUNNING"));
        assertThat(service.updateGit("kso-fy27", new UpdateDeployRequest("v2", null, null, null)).status())
                .isEqualTo(DeploymentStatus.UPDATING);

        when(client.stop("kso-fy27"))
                .thenReturn(new DeployerModuleState("kso-fy27", true, "STOPPED", List.of(), null));
        assertThat(service.stop("kso-fy27").status()).isEqualTo(DeploymentStatus.STOPPED);

        when(client.start("kso-fy27"))
                .thenReturn(new DeployerModuleState("kso-fy27", true, "RUNNING", List.of(), null));
        assertThat(service.start("kso-fy27").status()).isEqualTo(DeploymentStatus.RUNNING);

        when(client.logs("kso-fy27", "runtime", 200))
                .thenReturn(new DeployerLogsPayload("runtime", null, "OK", null, "line1"));
        assertThat(service.logs("kso-fy27", "runtime", 200).logs()).isEqualTo("line1");

        assertThatThrownBy(() -> service.uninstall("kso-fy27", true, "wrong", true))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("confirm='kso-fy27'");
        verify(client, never()).uninstall(any(), eq(true));

        when(modules.existsById(linkedModuleId)).thenReturn(true);
        service.uninstall("kso-fy27", true, "kso-fy27", true);
        verify(client).uninstall("kso-fy27", true);
        verify(repo).delete(e);
        verify(moduleService).delete(linkedModuleId);
    }

    @Test
    void syncRegisterCreatesOrRefreshesModule() {
        ModuleDeploymentEntity e = entity("kso-fy27", DeploymentSourceType.GIT, DeploymentStatus.RUNNING);
        e.setBaseUrl("http://kso-fy27-module:8092");
        when(repo.findBySlug("kso-fy27")).thenReturn(Optional.of(e));
        when(client.inspectModule("kso-fy27")).thenReturn(null);
        when(modules.findByModuleKey("kso-fy27")).thenReturn(Optional.empty());
        UUID createdId = UUID.randomUUID();
        ModuleResponse created = mock(ModuleResponse.class);
        when(created.id()).thenReturn(createdId);
        when(moduleService.create(any())).thenReturn(created);

        assertThat(service.syncRegister("kso-fy27").id()).isEqualTo(createdId);
        assertThat(e.getModuleId()).isEqualTo(createdId);
    }

    @Test
    void validatesSlugAndUrls() {
        assertThatThrownBy(() -> ModuleDeploymentService.validSlug("../bad")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ModuleDeploymentService.validSlug(null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ModuleDeploymentService.validHttpsUrl("http://github.com/a/b"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ModuleDeploymentService.validHttpsUrl("https://u:p@github.com/a/b"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ModuleDeploymentService.validHttpsUrl("not a url"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ModuleDeploymentService.validOptionalBaseUrl("ftp://x"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ModuleDeploymentService.validOptionalBaseUrl("http://bad url"))
                .isInstanceOf(ApiException.class);
        assertThat(ModuleDeploymentService.validOptionalBaseUrl("http://mod:8092/")).isEqualTo("http://mod:8092");
        assertThat(ModuleDeploymentService.validOptionalBaseUrl("   ")).isNull();
    }

    @Test
    void getAndListHandleDisabledDeployerAndFailuresGracefully() {
        ModuleDeploymentEntity e = entity("kso-fy27", DeploymentSourceType.GIT, DeploymentStatus.STOPPED);
        when(repo.findBySlug("kso-fy27")).thenReturn(Optional.of(e));
        when(repo.findAllByOrderBySlugAsc()).thenReturn(List.of(e));
        when(client.isEnabled()).thenReturn(false);

        assertThat(service.list()).singleElement().satisfies(r -> assertThat(r.status()).isEqualTo(DeploymentStatus.STOPPED));
        assertThat(service.get("kso-fy27").slug()).isEqualTo("kso-fy27");

        when(client.isEnabled()).thenReturn(true);
        when(client.listModules()).thenThrow(ApiException.badRequest("down"));
        when(client.inspectModule("kso-fy27")).thenThrow(ApiException.badRequest("down"));
        assertThat(service.list()).hasSize(1);
        assertThat(service.get("kso-fy27").slug()).isEqualTo("kso-fy27");

        when(repo.findBySlug("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get("missing")).isInstanceOf(ApiException.class);
    }

    @Test
    void reconcilesFailedRunningStoppedAndUnknownStates() {
        ModuleDeploymentEntity e = entity("kso-fy27", DeploymentSourceType.GIT, DeploymentStatus.INSTALLING);
        when(repo.findBySlug("kso-fy27")).thenReturn(Optional.of(e));
        when(client.isEnabled()).thenReturn(true);

        when(client.inspectModule("kso-fy27")).thenReturn(new DeployerModuleState("kso-fy27", true, "UPDATING",
                List.of(), new DeployerLastJob("j1", "UPDATE", "RUNNING", "t1", null, null, null)));
        assertThat(service.get("kso-fy27").status()).isEqualTo(DeploymentStatus.UPDATING);

        when(client.inspectModule("kso-fy27")).thenReturn(new DeployerModuleState("kso-fy27", true, "STOPPED",
                List.of(), new DeployerLastJob("j2", "INSTALL", "FAILED", "t1", "t2", null, "build error")));
        var failed = service.get("kso-fy27");
        assertThat(failed.status()).isEqualTo(DeploymentStatus.FAILED);
        assertThat(failed.lastError()).isEqualTo("build error");

        when(client.inspectModule("kso-fy27")).thenReturn(new DeployerModuleState("kso-fy27", true, "OTHER",
                List.of(), new DeployerLastJob("j3", "INSTALL", "SUCCEEDED", "t1", "t2", null, null)));
        assertThat(service.get("kso-fy27").status()).isEqualTo(DeploymentStatus.UNKNOWN);
        assertThat(e.getLastError()).isNull();

        assertThat(ModuleDeploymentService.resolveStatus(new DeployerModuleState("kso-fy27", true, null,
                List.of(), null))).isEqualTo(DeploymentStatus.UNKNOWN);
        assertThat(ModuleDeploymentService.resolveStatus(new DeployerModuleState("kso-fy27", true, "INSTALLING",
                List.of(), null))).isEqualTo(DeploymentStatus.INSTALLING);
    }

    @Test
    void deployFailureMarksEntityFailedAndZipUpdateChecksSourceType() {
        when(repo.findBySlug("broken")).thenReturn(Optional.empty());
        when(client.deployGit(any(), any(), any(), any(), any(), any())).thenThrow(new RuntimeException("boom"));
        assertThatThrownBy(() -> service.deployGit(new GitDeployRequest("broken", "https://github.com/a/b.git",
                null, null, null, null))).isInstanceOf(RuntimeException.class);

        ModuleDeploymentEntity zipEnt = entity("zipmod", DeploymentSourceType.ZIP, DeploymentStatus.RUNNING);
        when(repo.findBySlug("zipmod")).thenReturn(Optional.of(zipEnt));
        assertThatThrownBy(() -> service.updateGit("zipmod", null)).isInstanceOf(ApiException.class);

        assertThatThrownBy(() -> service.deployZip("zipmod", null, null, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.deployZip("zipmod",
                new MockMultipartFile("file", "empty.zip", "application/zip", new byte[0]), null, null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void syncRegisterRefreshesExistingLinkedModuleAndRejectsMissingBaseUrl() {
        ModuleDeploymentEntity e = entity("kso-fy27", DeploymentSourceType.GIT, DeploymentStatus.RUNNING);
        when(repo.findBySlug("kso-fy27")).thenReturn(Optional.of(e));
        when(client.inspectModule("kso-fy27")).thenReturn(null);
        assertThatThrownBy(() -> service.syncRegister("kso-fy27"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Base URL");

        UUID modId = UUID.randomUUID();
        e.setModuleId(modId);
        e.setBaseUrl("http://kso:8092");
        when(modules.existsById(modId)).thenReturn(true);
        ModuleResponse refreshed = mock(ModuleResponse.class);
        when(refreshed.id()).thenReturn(modId);
        when(moduleService.refreshManifest(modId)).thenReturn(refreshed);
        assertThat(service.syncRegister("kso-fy27").id()).isEqualTo(modId);
    }

    @Test
    void entityLifecycleHooksPopulateTimestamps() {
        ModuleDeploymentEntity e = new ModuleDeploymentEntity();
        e.prePersist();
        assertThat(e.getId()).isNotNull();
        assertThat(e.getCreatedAt()).isNotNull();
        assertThat(e.getUpdatedAt()).isNotNull();
        e.preUpdate();
        e.setCreatedBy("root");
        e.setUpdatedBy("root");
        assertThat(e.getCreatedBy()).isEqualTo("root");
        assertThat(e.getUpdatedBy()).isEqualTo("root");
    }

    private static ModuleDeploymentEntity entity(String slug, DeploymentSourceType src, DeploymentStatus st) {
        ModuleDeploymentEntity e = new ModuleDeploymentEntity();
        e.setId(UUID.randomUUID());
        e.setSlug(slug);
        e.setSourceType(src);
        e.setStatus(st);
        return e;
    }
}
