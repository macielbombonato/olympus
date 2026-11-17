package net.bombonato.olympus.registry.api.dto;

import java.util.List;
import java.util.Map;

import net.bombonato.olympus.registry.domain.MenuItem;

/** Enabled module as seen by the frontend ({@code GET /ui/modules}). */
public record UiModule(String key, String name, String icon, String routePrefix, String uiUrl,
        List<MenuItem> menuItems, Map<String, Object> i18n) {
}
