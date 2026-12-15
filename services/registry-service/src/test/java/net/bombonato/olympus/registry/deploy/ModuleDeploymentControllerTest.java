package net.bombonato.olympus.registry.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;

import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerStatusResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeploymentLogsResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.GitDeployRequest;
import net.bombonato.olympus.registry.deploy.DeployDtos.UpdateDeployRequest;

class ModuleDeploymentControllerTest {

    private final ModuleDeploymentService service = mock(ModuleDeploymentService.class);
    private final ModuleDeploymentController controller = new ModuleDeploymentController(service);

    @Test
    void everyEndpointRequiresPlatformLevelModuleDeployPermission() {
        List<Method> endpoints = Arrays.stream(ModuleDeploymentController.class.getDeclaredMethods())
                .filter(m -> !m.isSynthetic())
                .toList();
        assertThat(endpoints).isNotEmpty().allSatisfy(m -> {
            PreAuthorize ann = m.getAnnotation(PreAuthorize.class);
            assertThat(ann).as("Method %s must be annotated with @PreAuthorize", m.getName()).isNotNull();
            assertThat(ann.value()).isEqualTo("@perm.has('MODULE_DEPLOY')");
        });
    }

    @Test
    void delegatesAllEndpointsToService() {
        when(service.status()).thenReturn(new DeployerStatusResponse(true, true, null));
        assertThat(controller.status().enabled()).isTrue();

        controller.list();
        verify(service).list();

        controller.get("kso-fy27");
        verify(service).get("kso-fy27");

        GitDeployRequest gitReq = new GitDeployRequest("kso-fy27", "https://github.com/org/kso.git", null, null, null, null);
        assertThat(controller.deployGit(gitReq).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        MockMultipartFile file = new MockMultipartFile("file", "mod.zip", "application/zip", new byte[] { 1 });
        assertThat(controller.deployZip("kso-fy27", file, null, null).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        UpdateDeployRequest upd = new UpdateDeployRequest("main", null, null, null);
        assertThat(controller.updateGit("kso-fy27", upd).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        controller.start("kso-fy27");
        verify(service).start("kso-fy27");

        controller.stop("kso-fy27");
        verify(service).stop("kso-fy27");

        assertThat(controller.uninstall("kso-fy27", false, null, true).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        when(service.logs("kso-fy27", "job", 200))
                .thenReturn(new DeploymentLogsResponse("kso-fy27", "job", "RUNNING", "j1", null, "hi"));
        assertThat(controller.logs("kso-fy27", "job", 200).logs()).isEqualTo("hi");

        controller.syncRegister("kso-fy27");
        verify(service).syncRegister("kso-fy27");
    }
}
