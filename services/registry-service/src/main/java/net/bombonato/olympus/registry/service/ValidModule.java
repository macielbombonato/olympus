package net.bombonato.olympus.registry.service;

import java.util.List;
import java.util.Map;

import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.domain.MenuItem;

/** A module definition that passed {@link ModuleValidator}: trimmed, normalised and never-null collections. */
public record ValidModule(
        String key,
        String name,
        String description,
        String version,
        String baseUrl,
        String routePrefix,
        String healthPath,
        String uiUrl,
        String icon,
        List<MenuItem> menuItems,
        List<PermissionDto> permissions,
        List<String> publicPaths,
        Map<String, Object> i18n) {
}
