package net.bombonato.olympus.registry.service;

import static net.bombonato.olympus.registry.TestData.module;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.CatalogPermission;
import net.bombonato.olympus.registry.api.dto.InternalRoute;
import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.domain.MenuItem;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModulePermissionEntity;
import net.bombonato.olympus.registry.domain.ModulePermissionRepository;
import net.bombonato.olympus.registry.domain.ModuleRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ModuleServiceTest {

    @Mock
    ModuleRepository modules;
    @Mock
    ModulePermissionRepository permissions;
    @Mock
    ManifestClient manifestClient;
    @Mock
    HealthChecker healthChecker;
    @Mock
    AuditPublisher audit;

    ModuleService service;

    private static final Manifest MANIFEST = new Manifest("example", "Example Tasks", "2.0.0", "Demo plugin",
            "example", "/actuator/health", new Manifest.Ui("/api/modules/example/ui/index.html", "checklist"),
            List.of(new MenuItem("Tasks", "menu.tasks", "tasks", "list-check", "EXAMPLE_TASK_READ")),
            List.of(new PermissionDto("EXAMPLE_TASK_READ", "Read tasks")),
            List.of("/ui/**", "/actuator/health"),
            Map.of("en", Map.of("menu", Map.of("tasks", "Tasks"))));

    @BeforeEach
    void setUp() {
        service = new ModuleService(modules, permissions, new ModuleValidator(), manifestClient, healthChecker, audit,
                new ObjectMapper());
        when(modules.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(modules.findByModuleKey(anyString())).thenReturn(Optional.empty());
        when(modules.findByRoutePrefix(anyString())).thenReturn(Optional.empty());
        when(permissions.findByKeyIn(any())).thenReturn(List.of());
    }

    @Test
    void createWithImportManifestFillsMissingFieldsAndExplicitValuesWin() {
        when(manifestClient.fetch("http://example:8090")).thenReturn(MANIFEST);
        ModuleRequest req = new ModuleRequest(null, "My Example", null, null, "http://example:8090", "ex", null,
                null, null, true, null, null, null, null, true);

        ModuleResponse out = service.create(req);

        assertThat(out.key()).isEqualTo("example");
        assertThat(out.name()).isEqualTo("My Example");
        assertThat(out.routePrefix()).isEqualTo("ex");
        assertThat(out.version()).isEqualTo("2.0.0");
        assertThat(out.uiUrl()).isEqualTo("/api/modules/example/ui/index.html");
        assertThat(out.icon()).isEqualTo("checklist");
        assertThat(out.enabled()).isTrue();
        assertThat(out.permissions()).extracting(PermissionDto::key).containsExactly("EXAMPLE_TASK_READ");
        assertThat(out.menuItems()).hasSize(1);
        assertThat(out.publicPaths()).containsExactly("/ui/**", "/actuator/health");
        verify(audit).record(eq("registry-service"), eq("Module"), any(), eq("CREATE"), anyString());
    }

    @Test
    void createWithoutImportDoesNotCallManifest() {
        ModuleRequest req = new ModuleRequest("example", "Example", null, null, "http://example:8090", "example",
                null, null, null, null, null, null, null, null, null);

        ModuleResponse out = service.create(req);

        assertThat(out.enabled()).isFalse();
        verify(manifestClient, never()).fetch(anyString());
    }

    @Test
    void duplicateKeyIsConflict() {
        when(modules.findByModuleKey("example")).thenReturn(Optional.of(module("example", true, List.of(), List.of())));
        ModuleRequest req = new ModuleRequest("example", "Example", null, null, "http://example:8090", "example",
                null, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service.create(req))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void permissionDeclaredByAnotherModuleIsConflict() {
        ModuleEntity other = module("other", true, List.of(), List.of());
        when(permissions.findByKeyIn(any())).thenReturn(
                List.of(new ModulePermissionEntity(other, "EXAMPLE_TASK_READ", "x")));
        ModuleRequest req = new ModuleRequest("example", "Example", null, null, "http://example:8090", "example",
                null, null, null, null, null, List.of(new PermissionDto("EXAMPLE_TASK_READ", null)), null, null, null);

        assertThatThrownBy(() -> service.create(req))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessage()).contains("other");
                });
    }

    @Test
    void refreshManifestResyncsPermissionsMenuAndVersion() {
        ModuleEntity m = module("example", true, List.of("EXAMPLE_OLD"), List.of());
        m.setVersion("1.0.0");
        when(modules.findWithPermissions(m.getId())).thenReturn(Optional.of(m));
        when(manifestClient.fetch(m.getBaseUrl())).thenReturn(MANIFEST);

        ModuleResponse out = service.refreshManifest(m.getId());

        assertThat(out.version()).isEqualTo("2.0.0");
        assertThat(out.permissions()).extracting(PermissionDto::key).containsExactly("EXAMPLE_TASK_READ");
        assertThat(out.menuItems()).hasSize(1);
        assertThat(out.i18n()).containsKey("en");
        assertThat(out.enabled()).isTrue();
        verify(audit).record(eq("registry-service"), eq("Module"), eq(m.getId()), eq("UPDATE"), anyString());
    }

    @Test
    void syncPermissionsKeepsExistingEntities() {
        ModuleEntity m = module("example", true, List.of("EXAMPLE_A", "EXAMPLE_B"), List.of());
        ModulePermissionEntity a = m.getPermissions().get(0);

        ModuleService.syncPermissions(m, List.of(new PermissionDto("EXAMPLE_A", "new"),
                new PermissionDto("EXAMPLE_C", "c")));

        assertThat(m.getPermissions()).extracting(ModulePermissionEntity::getKey)
                .containsExactly("EXAMPLE_A", "EXAMPLE_C");
        assertThat(m.getPermissions().get(0)).isSameAs(a);
        assertThat(a.getDescription()).isEqualTo("new");
    }

    @Test
    void enableAndDisableAreAudited() {
        ModuleEntity m = module("example", false, List.of(), List.of());
        when(modules.findWithPermissions(m.getId())).thenReturn(Optional.of(m));

        assertThat(service.setEnabled(m.getId(), true).enabled()).isTrue();
        assertThat(service.setEnabled(m.getId(), false).enabled()).isFalse();

        verify(audit).record(eq("registry-service"), eq("Module"), eq(m.getId()), eq("ENABLE"), anyString());
        verify(audit).record(eq("registry-service"), eq("Module"), eq(m.getId()), eq("DISABLE"), anyString());
    }

    @Test
    void deleteIsAudited() {
        ModuleEntity m = module("example", false, List.of(), List.of());
        when(modules.findWithPermissions(m.getId())).thenReturn(Optional.of(m));

        service.delete(m.getId());

        verify(modules).delete(m);
        verify(audit).record(eq("registry-service"), eq("Module"), eq(m.getId()), eq("DELETE"), anyString());
    }

    @Test
    void routesListEnabledModules() {
        ModuleEntity m = module("example", true, List.of(), List.of());
        m.setPublicPaths(List.of("/ui/**"));
        when(modules.findEnabledWithPermissions()).thenReturn(List.of(m));

        assertThat(service.routes()).containsExactly(
                new InternalRoute("example", "example", "http://example:8090", List.of("/ui/**")));
    }

    @Test
    void catalogContainsCoreThenModulePermissions() {
        ModuleEntity m = module("example", true, List.of("EXAMPLE_TASK_READ"), List.of());
        when(permissions.findAllWithModule()).thenReturn(m.getPermissions());

        List<CatalogPermission> catalog = service.catalog();

        assertThat(catalog).filteredOn(c -> c.source().equals("core")).extracting(CatalogPermission::key)
                .contains("USER_LIST", "MODULE_MANAGE");
        assertThat(catalog.get(catalog.size() - 1))
                .isEqualTo(new CatalogPermission("EXAMPLE_TASK_READ", "EXAMPLE_TASK_READ desc", "example", "Example"));
        assertThat(catalog).filteredOn(c -> c.key().equals("USER_LIST")).singleElement()
                .satisfies(c -> assertThat(c.category()).isEqualTo("users"));
    }
}
