package net.bombonato.olympus.registry.service;

import static net.bombonato.olympus.registry.TestData.module;
import static net.bombonato.olympus.registry.TestData.principal;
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
import java.util.UUID;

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
import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.domain.MenuItem;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModulePermissionRepository;
import net.bombonato.olympus.registry.domain.ModuleRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ModuleServiceLifecycleTest {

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
    ModuleEntity existing;

    @BeforeEach
    void setUp() {
        service = new ModuleService(modules, permissions, new ModuleValidator(), manifestClient, healthChecker, audit,
                new ObjectMapper());
        existing = module("example", false, List.of("EXAMPLE_READ"), List.of());
        existing.setVersion("1.0.0");
        when(modules.findWithPermissions(existing.getId())).thenReturn(Optional.of(existing));
        when(modules.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(modules.findByModuleKey(anyString())).thenReturn(Optional.empty());
        when(modules.findByRoutePrefix(anyString())).thenReturn(Optional.empty());
        when(permissions.findByKeyIn(any())).thenReturn(List.of());
    }

    private static ModuleRequest update(String baseUrl, Boolean enabled, Boolean importManifest) {
        return new ModuleRequest("example", "Example v2", null, "2.0.0", baseUrl, "example", null, null, null,
                enabled, List.of(), List.of(new PermissionDto("EXAMPLE_READ", "Read")), List.of("/ui/**"), Map.of(),
                importManifest);
    }

    @Test
    void listGetAndPreview() {
        when(modules.findAllWithPermissions()).thenReturn(List.of(existing));
        Manifest mf = new Manifest("example", "Example", null, null, null, null, null, null, null, null, null);
        when(manifestClient.fetch("http://example:8090")).thenReturn(mf);

        assertThat(service.list()).extracting(ModuleResponse::key).containsExactly("example");
        assertThat(service.get(existing.getId()).name()).isEqualTo("Example");
        assertThat(service.preview("http://example:8090")).isSameAs(mf);
    }

    @Test
    void unknownModuleIsNotFound() {
        UUID other = UUID.randomUUID();
        when(modules.findWithPermissions(other)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(other))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void updateKeepsEnabledWhenNullAndChangesItWhenGiven() {
        ModuleResponse kept = service.update(existing.getId(), update("http://example:8090", null, null));
        assertThat(kept.enabled()).isFalse();
        assertThat(kept.name()).isEqualTo("Example v2");
        assertThat(kept.version()).isEqualTo("2.0.0");

        ModuleResponse enabled = service.update(existing.getId(), update("http://example:8090", true, false));
        assertThat(enabled.enabled()).isTrue();
        verify(audit, org.mockito.Mockito.times(2)).record(eq(ModuleService.SERVICE), eq(ModuleService.ENTITY),
                eq(existing.getId()), eq("UPDATE"), anyString());
        verify(manifestClient, never()).fetch(any());
    }

    @Test
    void updateWithImportFetchesFromStoredBaseUrlButStillRequiresBaseUrlInBody() {
        when(manifestClient.fetch("http://example:8090")).thenReturn(new Manifest("example", "Example", "3.0.0", null,
                "example", null, null, null, null, null, null));

        assertThatThrownBy(() -> service.update(existing.getId(), new ModuleRequest(null, null, null, null, " ", null,
                null, null, null, null, null, null, null, null, true)))
                .isInstanceOfSatisfying(ModuleValidationException.class,
                        e -> assertThat(e.errors()).containsOnlyKeys("baseUrl"));
        verify(manifestClient).fetch("http://example:8090");
    }

    @Test
    void updateWithImportPrefersTheBodyBaseUrl() {
        when(manifestClient.fetch("http://other:9000")).thenReturn(new Manifest("example", "Example", "4.0.0", null,
                "example", null, null, null, null, null, null));

        ModuleResponse r = service.update(existing.getId(), new ModuleRequest(null, null, null, null,
                "http://other:9000", null, null, null, null, null, null, null, null, null, true));

        assertThat(r.baseUrl()).isEqualTo("http://other:9000");
    }

    @Test
    void routePrefixUsedByAnotherModuleIsConflict() {
        ModuleEntity other = module("other", true, List.of(), List.of());
        when(modules.findByRoutePrefix("example")).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.update(existing.getId(), update("http://example:8090", null, null)))
                .isInstanceOf(ApiException.class).hasMessageContaining("already used by module 'other'");
    }

    @Test
    void sameModuleDoesNotConflictWithItself() {
        when(modules.findByModuleKey("example")).thenReturn(Optional.of(existing));
        when(modules.findByRoutePrefix("example")).thenReturn(Optional.of(existing));
        assertThat(service.update(existing.getId(), update("http://example:8090", null, null)).key())
                .isEqualTo("example");
    }

    @Test
    void enablingAnAlreadyEnabledModuleOnlyAudits() {
        existing.setEnabled(true);
        service.setEnabled(existing.getId(), true);
        verify(modules, never()).saveAndFlush(any());
        verify(audit).record(eq(ModuleService.SERVICE), eq(ModuleService.ENTITY), eq(existing.getId()), eq("ENABLE"),
                anyString());
    }

    @Test
    void refreshRejectsManifestOfAnotherModule() {
        when(manifestClient.fetch(existing.getBaseUrl())).thenReturn(new Manifest("intruder", "X", null, null, null,
                null, null, null, null, null, null));
        assertThatThrownBy(() -> service.refreshManifest(existing.getId()))
                .isInstanceOf(ApiException.class).hasMessageContaining("does not match");
    }

    @Test
    void refreshWithSparseManifestKeepsVersionAndClearsLists() {
        existing.setUiUrl("/api/modules/example/ui/index.html");
        when(manifestClient.fetch(existing.getBaseUrl())).thenReturn(new Manifest(null, "Example", null, null, null,
                null, null, null, null, null, null));

        ModuleResponse r = service.refreshManifest(existing.getId());

        assertThat(r.version()).isEqualTo("1.0.0");
        assertThat(r.uiUrl()).isEqualTo("/api/modules/example/ui/index.html");
        assertThat(r.permissions()).isEmpty();
        assertThat(r.menuItems()).isEmpty();
    }

    @Test
    void healthCheckProbesAndReloads() {
        service.healthCheck(existing.getId());
        verify(healthChecker).checkAndStore(existing);
    }

    @Test
    void uiModulesAreFilteredForTheCaller() {
        ModuleEntity enabled = module("example", true, List.of("EXAMPLE_READ"),
                List.of(new MenuItem("Tasks", null, "tasks", null, "EXAMPLE_READ")));
        when(modules.findEnabledWithPermissions()).thenReturn(List.of(enabled));

        assertThat(service.uiModules(principal(false, "EXAMPLE_READ"))).hasSize(1);
        assertThat(service.uiModules(principal(false))).isEmpty();
    }
}
