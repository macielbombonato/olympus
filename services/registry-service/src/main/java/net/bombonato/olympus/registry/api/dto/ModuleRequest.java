package net.bombonato.olympus.registry.api.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import net.bombonato.olympus.registry.domain.MenuItem;

/**
 * Body of {@code POST /modules} and {@code PUT /modules/{id}}. Required fields (key, name, baseUrl, routePrefix)
 * are validated after an optional manifest import, so with {@code importManifest: true} only {@code baseUrl}
 * is strictly needed. {@code enabled} null means "keep" on update and {@code false} on create.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ModuleRequest(
        String key,
        String name,
        String description,
        String version,
        String baseUrl,
        String routePrefix,
        String healthPath,
        String uiUrl,
        String icon,
        Boolean enabled,
        List<MenuItem> menuItems,
        List<PermissionDto> permissions,
        List<String> publicPaths,
        Map<String, Object> i18n,
        Boolean importManifest) {

    public boolean shouldImportManifest() {
        return Boolean.TRUE.equals(importManifest);
    }

    /** Returns a copy where every null field is taken from the manifest (explicit body values win). */
    public ModuleRequest withDefaultsFrom(Manifest m) {
        return new ModuleRequest(
                firstNonBlank(key, m.key()),
                firstNonBlank(name, m.name()),
                firstNonBlank(description, m.description()),
                firstNonBlank(version, m.version()),
                baseUrl,
                firstNonBlank(routePrefix, m.routePrefix()),
                firstNonBlank(healthPath, m.healthPath()),
                firstNonBlank(uiUrl, m.uiUrl()),
                firstNonBlank(icon, m.uiIcon()),
                enabled,
                menuItems != null ? menuItems : m.menu(),
                permissions != null ? permissions : m.permissions(),
                publicPaths != null ? publicPaths : m.publicPaths(),
                i18n != null ? i18n : m.i18n(),
                importManifest);
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}
