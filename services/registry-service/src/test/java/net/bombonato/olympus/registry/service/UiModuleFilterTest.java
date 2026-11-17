package net.bombonato.olympus.registry.service;

import static net.bombonato.olympus.registry.TestData.module;
import static net.bombonato.olympus.registry.TestData.principal;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.registry.api.dto.UiModule;
import net.bombonato.olympus.registry.domain.MenuItem;
import net.bombonato.olympus.registry.domain.ModuleEntity;

class UiModuleFilterTest {

    private static final MenuItem READ = new MenuItem("Tasks", "menu.tasks", "tasks", null, "EXAMPLE_TASK_READ");
    private static final MenuItem ADMIN = new MenuItem("Admin", null, "admin", null, "EXAMPLE_TASK_ADMIN");
    private static final MenuItem OPEN = new MenuItem("About", null, "about", null, null);

    private final ModuleEntity example = module("example", true,
            List.of("EXAMPLE_TASK_READ", "EXAMPLE_TASK_ADMIN"), List.of(READ, ADMIN));

    @Test
    void filtersMenuItemsByCallerPermissions() {
        List<UiModule> out = UiModuleFilter.visibleTo(List.of(example), principal(false, "EXAMPLE_TASK_READ"));

        assertThat(out).singleElement().satisfies(m -> {
            assertThat(m.key()).isEqualTo("example");
            assertThat(m.menuItems()).containsExactly(READ);
        });
    }

    @Test
    void rootSeesEveryMenuItem() {
        List<UiModule> out = UiModuleFilter.visibleTo(List.of(example), principal(true));

        assertThat(out).singleElement().satisfies(m -> assertThat(m.menuItems()).containsExactly(READ, ADMIN));
    }

    @Test
    void moduleWithNoVisibleItemsIsOmitted() {
        assertThat(UiModuleFilter.visibleTo(List.of(example), principal(false, "USER_LIST"))).isEmpty();
    }

    @Test
    void moduleWithoutPermissionsIsAlwaysShown() {
        ModuleEntity noPerms = module("docs", true, List.of(), List.of());
        ModuleEntity openMenu = module("about", true, List.of(), List.of(OPEN));

        List<UiModule> out = UiModuleFilter.visibleTo(List.of(noPerms, openMenu), principal(false));

        assertThat(out).extracting(UiModule::key).containsExactly("about", "docs");
    }

    @Test
    void itemsWithoutPermissionAreVisibleToEveryone() {
        ModuleEntity mixed = module("mixed", true, List.of("MIXED_ADMIN"),
                List.of(OPEN, new MenuItem("Admin", null, "admin", null, "MIXED_ADMIN")));

        List<UiModule> out = UiModuleFilter.visibleTo(List.of(mixed), principal(false));

        assertThat(out).singleElement().satisfies(m -> assertThat(m.menuItems()).containsExactly(OPEN));
    }

    @Test
    void disabledModulesAreExcluded() {
        ModuleEntity disabled = module("off", false, List.of(), List.of(OPEN));

        assertThat(UiModuleFilter.visibleTo(List.of(disabled), principal(true))).isEmpty();
    }
}
