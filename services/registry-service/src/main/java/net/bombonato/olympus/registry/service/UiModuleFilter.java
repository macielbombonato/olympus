package net.bombonato.olympus.registry.service;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.registry.api.dto.UiModule;
import net.bombonato.olympus.registry.domain.MenuItem;
import net.bombonato.olympus.registry.domain.ModuleEntity;

/**
 * Builds the frontend module list for a caller: disabled modules are dropped, menu items are filtered by the
 * caller's permissions (root sees everything), and a module left with no visible menu item is omitted unless it
 * declares no permissions at all.
 */
public final class UiModuleFilter {

    private UiModuleFilter() {
    }

    public static List<UiModule> visibleTo(List<ModuleEntity> modules, OlympusPrincipal principal) {
        return modules.stream()
                .filter(ModuleEntity::isEnabled)
                .map(m -> toUi(m, principal))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(UiModule::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(UiModule::key))
                .toList();
    }

    static UiModule toUi(ModuleEntity m, OlympusPrincipal principal) {
        List<MenuItem> visible = m.getMenuItems().stream()
                .filter(item -> canSee(item, principal))
                .toList();
        if (visible.isEmpty() && m.hasPermissions()) {
            return null;
        }
        return new UiModule(m.getKey(), m.getName(), m.getIcon(), m.getRoutePrefix(), m.getUiUrl(), visible,
                m.getI18n());
    }

    static boolean canSee(MenuItem item, OlympusPrincipal principal) {
        if (item.permission() == null || item.permission().isBlank()) {
            return true;
        }
        return principal != null && principal.has(item.permission());
    }
}
