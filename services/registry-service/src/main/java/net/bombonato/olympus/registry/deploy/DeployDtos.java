package net.bombonato.olympus.registry.deploy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request/response DTOs for hosted module deployments. */
public final class DeployDtos {

    private DeployDtos() {
    }

    public record DeployerStatusResponse(boolean enabled, boolean reachable, String message) {
    }

    public record GitDeployRequest(
            String slug,
            String gitUrl,
            String gitRef,
            String gitToken,
            String githubToken,
            String baseUrlOverride) {
    }

    public record UpdateDeployRequest(
            String gitRef,
            String gitToken,
            String githubToken,
            String baseUrlOverride) {
    }

    public record ContainerStateDto(String name, String service, String state, String health) {
    }

    public record DeploymentResponse(
            UUID id,
            String slug,
            DeploymentSourceType sourceType,
            String gitUrl,
            String gitRef,
            String archiveName,
            String baseUrl,
            UUID moduleId,
            DeploymentStatus status,
            String lastJobId,
            String lastError,
            List<ContainerStateDto> containers,
            Instant createdAt,
            Instant updatedAt,
            String createdBy,
            String updatedBy) {

        public static DeploymentResponse of(ModuleDeploymentEntity e, List<ContainerStateDto> containers) {
            return new DeploymentResponse(
                    e.getId(), e.getSlug(), e.getSourceType(), e.getGitUrl(), e.getGitRef(), e.getArchiveName(),
                    e.getBaseUrl(), e.getModuleId(), e.getStatus(), e.getLastJobId(), e.getLastError(),
                    containers == null ? List.of() : List.copyOf(containers),
                    e.getCreatedAt(), e.getUpdatedAt(), e.getCreatedBy(), e.getUpdatedBy());
        }
    }

    public record DeploymentLogsResponse(
            String slug,
            String source,
            String status,
            String jobId,
            String error,
            String logs) {
    }

    /** Wire DTOs returned by the internal {@code module-deployer} HTTP service. */
    public record DeployerJobAck(String jobId, String slug, String action, String status) {
    }

    public record DeployerLastJob(
            String id,
            String action,
            String status,
            String startedAt,
            String finishedAt,
            String baseUrl,
            String error) {
    }

    public record DeployerModuleState(
            String slug,
            boolean present,
            String runtimeStatus,
            List<ContainerStateDto> containers,
            DeployerLastJob lastJob) {
    }

    public record DeployerLogsPayload(String source, String jobId, String status, String error, String logs) {
    }
}
