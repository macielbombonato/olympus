package net.bombonato.olympus.registry.api.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.bombonato.olympus.registry.domain.HealthStatus;
import net.bombonato.olympus.registry.domain.MenuItem;
import net.bombonato.olympus.registry.domain.ModuleEntity;

/** {@code Module} as defined by the API contract. */
public record ModuleResponse(
        UUID id,
        String key,
        String name,
        String description,
        String version,
        String baseUrl,
        String routePrefix,
        String healthPath,
        String uiUrl,
        String icon,
        boolean enabled,
        HealthStatus healthStatus,
        Instant lastHealthCheckAt,
        String lastHealthError,
        List<MenuItem> menuItems,
        List<PermissionDto> permissions,
        List<String> publicPaths,
        Map<String, Object> i18n,
        Instant createdAt,
        Instant updatedAt) {

    public static ModuleResponse of(ModuleEntity m) {
        return new ModuleResponse(m.getId(), m.getKey(), m.getName(), m.getDescription(), m.getVersion(),
                m.getBaseUrl(), m.getRoutePrefix(), m.getHealthPath(), m.getUiUrl(), m.getIcon(), m.isEnabled(),
                m.getHealthStatus(), m.getLastHealthCheckAt(), m.getLastHealthError(),
                List.copyOf(m.getMenuItems()),
                m.getPermissions().stream().map(p -> new PermissionDto(p.getKey(), p.getDescription())).toList(),
                List.copyOf(m.getPublicPaths()), m.getI18n(), m.getCreatedAt(), m.getUpdatedAt());
    }
}
