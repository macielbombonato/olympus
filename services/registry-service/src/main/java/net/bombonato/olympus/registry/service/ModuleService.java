package net.bombonato.olympus.registry.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.CatalogPermission;
import net.bombonato.olympus.registry.api.dto.InternalRoute;
import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.api.dto.PermissionDto;
import net.bombonato.olympus.registry.api.dto.UiModule;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModulePermissionEntity;
import net.bombonato.olympus.registry.domain.ModulePermissionRepository;
import net.bombonato.olympus.registry.domain.ModuleRepository;

@Service
public class ModuleService {

    static final String SERVICE = "registry-service";
    static final String ENTITY = "Module";

    private final ModuleRepository modules;
    private final ModulePermissionRepository permissions;
    private final ModuleValidator validator;
    private final ManifestClient manifestClient;
    private final HealthChecker healthChecker;
    private final AuditPublisher audit;
    private final ObjectMapper objectMapper;

    public ModuleService(ModuleRepository modules, ModulePermissionRepository permissions, ModuleValidator validator,
            ManifestClient manifestClient, HealthChecker healthChecker, AuditPublisher audit,
            ObjectMapper objectMapper) {
        this.modules = modules;
        this.permissions = permissions;
        this.validator = validator;
        this.manifestClient = manifestClient;
        this.healthChecker = healthChecker;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<ModuleResponse> list() {
        return modules.findAllWithPermissions().stream().map(ModuleResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public ModuleResponse get(UUID id) {
        return ModuleResponse.of(load(id));
    }

    public Manifest preview(String baseUrl) {
        return manifestClient.fetch(baseUrl);
    }

    @Transactional
    public ModuleResponse create(ModuleRequest request) {
        ModuleRequest effective = request.shouldImportManifest()
                ? request.withDefaultsFrom(manifestClient.fetch(request.baseUrl()))
                : request;
        ValidModule v = validator.validate(effective);
        ensureUnique(v, null);

        ModuleEntity m = new ModuleEntity();
        m.setEnabled(Boolean.TRUE.equals(request.enabled()));
        apply(m, v);
        String actor = actor();
        m.setCreatedBy(actor);
        m.setUpdatedBy(actor);
        ModuleEntity saved = modules.saveAndFlush(m);
        record(saved, "CREATE");
        return ModuleResponse.of(saved);
    }

    @Transactional
    public ModuleResponse update(UUID id, ModuleRequest request) {
        ModuleEntity m = load(id);
        ModuleRequest effective = request.shouldImportManifest()
                ? request.withDefaultsFrom(manifestClient.fetch(
                        request.baseUrl() != null && !request.baseUrl().isBlank() ? request.baseUrl() : m.getBaseUrl()))
                : request;
        ValidModule v = validator.validate(effective);
        ensureUnique(v, m.getId());
        if (request.enabled() != null) {
            m.setEnabled(request.enabled());
        }
        apply(m, v);
        m.setUpdatedBy(actor());
        ModuleEntity saved = modules.saveAndFlush(m);
        record(saved, "UPDATE");
        return ModuleResponse.of(saved);
    }

    @Transactional
    public ModuleResponse setEnabled(UUID id, boolean enabled) {
        ModuleEntity m = load(id);
        if (m.isEnabled() != enabled) {
            m.setEnabled(enabled);
            m.setUpdatedBy(actor());
            m = modules.saveAndFlush(m);
        }
        record(m, enabled ? "ENABLE" : "DISABLE");
        return ModuleResponse.of(m);
    }

    /** Re-reads the manifest and re-syncs permissions, menu, i18n, public paths, version and UI URL. */
    @Transactional
    public ModuleResponse refreshManifest(UUID id) {
        ModuleEntity m = load(id);
        Manifest mf = manifestClient.fetch(m.getBaseUrl());
        if (mf.key() != null && !mf.key().equals(m.getKey())) {
            throw ApiException.badRequest("Manifest key '" + mf.key() + "' does not match module key '"
                    + m.getKey() + "'");
        }
        ModuleRequest request = new ModuleRequest(m.getKey(), m.getName(), m.getDescription(),
                mf.version() != null ? mf.version() : m.getVersion(),
                m.getBaseUrl(), m.getRoutePrefix(), m.getHealthPath(),
                mf.uiUrl() != null ? mf.uiUrl() : m.getUiUrl(),
                m.getIcon(), null,
                mf.menu() != null ? mf.menu() : List.of(),
                mf.permissions() != null ? mf.permissions() : List.of(),
                mf.publicPaths() != null ? mf.publicPaths() : List.of(),
                mf.i18n() != null ? mf.i18n() : Map.of(),
                false);
        ValidModule v = validator.validate(request);
        ensureUnique(v, m.getId());
        apply(m, v);
        m.setUpdatedBy(actor());
        ModuleEntity saved = modules.saveAndFlush(m);
        record(saved, "UPDATE");
        return ModuleResponse.of(saved);
    }

    public ModuleResponse healthCheck(UUID id) {
        ModuleEntity m = load(id);
        healthChecker.checkAndStore(m);
        return ModuleResponse.of(load(id));
    }

    @Transactional
    public void delete(UUID id) {
        ModuleEntity m = load(id);
        modules.delete(m);
        record(m, "DELETE");
    }

    @Transactional(readOnly = true)
    public List<UiModule> uiModules(OlympusPrincipal principal) {
        return UiModuleFilter.visibleTo(modules.findEnabledWithPermissions(), principal);
    }

    @Transactional(readOnly = true)
    public List<InternalRoute> routes() {
        return modules.findEnabledWithPermissions().stream()
                .map(m -> new InternalRoute(m.getKey(), m.getRoutePrefix(), m.getBaseUrl(),
                        List.copyOf(m.getPublicPaths())))
                .sorted(Comparator.comparing(InternalRoute::key))
                .toList();
    }

    /** Core permissions first (by category, then key), followed by module permissions (by module key, then key). */
    @Transactional(readOnly = true)
    public List<CatalogPermission> catalog() {
        List<CatalogPermission> out = new ArrayList<>();
        Arrays.stream(CorePermission.values())
                .map(p -> new CatalogPermission(p.name(), p.description(), CatalogPermission.CORE_SOURCE, p.category()))
                .sorted(Comparator.comparing(CatalogPermission::category).thenComparing(CatalogPermission::key))
                .forEach(out::add);
        permissions.findAllWithModule().stream()
                .map(p -> new CatalogPermission(p.getKey(), p.getDescription(), p.getModule().getKey(),
                        p.getModule().getName()))
                .sorted(Comparator.comparing(CatalogPermission::source).thenComparing(CatalogPermission::key))
                .forEach(out::add);
        return out;
    }

    private ModuleEntity load(UUID id) {
        return modules.findWithPermissions(id).orElseThrow(() -> ApiException.notFound("Module " + id));
    }

    private void ensureUnique(ValidModule v, UUID selfId) {
        modules.findByModuleKey(v.key()).filter(o -> !o.getId().equals(selfId)).ifPresent(o -> {
            throw ApiException.conflict("A module with key '" + v.key() + "' already exists");
        });
        modules.findByRoutePrefix(v.routePrefix()).filter(o -> !o.getId().equals(selfId)).ifPresent(o -> {
            throw ApiException.conflict("Route prefix '" + v.routePrefix() + "' is already used by module '"
                    + o.getKey() + "'");
        });
        if (v.permissions().isEmpty()) {
            return;
        }
        Set<String> keys = v.permissions().stream().map(PermissionDto::key).collect(Collectors.toSet());
        List<String> clashes = permissions.findByKeyIn(keys).stream()
                .filter(p -> !p.getModule().getId().equals(selfId))
                .map(p -> p.getKey() + " (module '" + p.getModule().getKey() + "')")
                .sorted()
                .toList();
        if (!clashes.isEmpty()) {
            throw ApiException.conflict("Permission keys already declared by other modules: " + clashes);
        }
    }

    static void apply(ModuleEntity m, ValidModule v) {
        m.setKey(v.key());
        m.setName(v.name());
        m.setDescription(v.description());
        m.setVersion(v.version());
        m.setBaseUrl(v.baseUrl());
        m.setRoutePrefix(v.routePrefix());
        m.setHealthPath(v.healthPath());
        m.setUiUrl(v.uiUrl());
        m.setIcon(v.icon());
        m.setMenuItems(new ArrayList<>(v.menuItems()));
        m.setPublicPaths(new ArrayList<>(v.publicPaths()));
        m.setI18n(new LinkedHashMap<>(v.i18n()));
        syncPermissions(m, v.permissions());
    }

    /** Diff-based so unchanged keys are updated in place (avoids delete+insert unique-key clashes on flush). */
    static void syncPermissions(ModuleEntity m, List<PermissionDto> desired) {
        Map<String, PermissionDto> wanted = desired.stream()
                .collect(Collectors.toMap(PermissionDto::key, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        m.getPermissions().removeIf(p -> !wanted.containsKey(p.getKey()));
        Map<String, ModulePermissionEntity> existing = m.getPermissions().stream()
                .collect(Collectors.toMap(ModulePermissionEntity::getKey, Function.identity()));
        wanted.values().forEach(p -> {
            ModulePermissionEntity e = existing.get(p.key());
            if (e != null) {
                e.setDescription(p.description());
            } else {
                m.getPermissions().add(new ModulePermissionEntity(m, p.key(), p.description()));
            }
        });
    }

    private void record(ModuleEntity m, String action) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("key", m.getKey());
        details.put("name", m.getName());
        details.put("routePrefix", m.getRoutePrefix());
        details.put("baseUrl", m.getBaseUrl());
        details.put("enabled", m.isEnabled());
        details.put("version", m.getVersion());
        String json;
        try {
            json = objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            json = details.toString();
        }
        audit.record(SERVICE, ENTITY, m.getId(), action, json);
    }

    private static String actor() {
        return CurrentUser.find().map(OlympusPrincipal::username).orElse("system");
    }
}
