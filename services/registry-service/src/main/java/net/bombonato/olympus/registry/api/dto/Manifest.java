package net.bombonato.olympus.registry.api.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import net.bombonato.olympus.registry.domain.MenuItem;

/** Module manifest served at {@code GET {baseUrl}/.well-known/module-manifest}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Manifest(
        String key,
        String name,
        String version,
        String description,
        String routePrefix,
        String healthPath,
        Ui ui,
        List<MenuItem> menu,
        List<PermissionDto> permissions,
        List<String> publicPaths,
        Map<String, Object> i18n) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Ui(String url, String icon) {
    }

    public String uiUrl() {
        return ui == null ? null : ui.url();
    }

    public String uiIcon() {
        return ui == null ? null : ui.icon();
    }
}
