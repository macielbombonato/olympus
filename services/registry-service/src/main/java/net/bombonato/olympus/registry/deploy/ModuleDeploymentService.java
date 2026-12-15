package net.bombonato.olympus.registry.deploy;

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.ContainerStateDto;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerJobAck;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerLogsPayload;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerModuleState;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerStatusResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeploymentLogsResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeploymentResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.GitDeployRequest;
import net.bombonato.olympus.registry.deploy.DeployDtos.UpdateDeployRequest;
import net.bombonato.olympus.registry.domain.ModuleRepository;
import net.bombonato.olympus.registry.service.ModuleService;

/**
 * Coordinates hosted module installations between {@code registry-service}, the opt-in {@code module-deployer} and the
 * platform's module catalog. Never stores Git/GitHub tokens in the database or in audit logs.
 */
@Service
public class ModuleDeploymentService {

    static final String SERVICE = "registry-service";
    static final String ENTITY = "ModuleDeployment";
    private static final Pattern SLUG = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");
    private static final long MAX_ZIP_BYTES = 128L * 1024 * 1024;

    private final ModuleDeploymentRepository repo;
    private final DeployerClient client;
    private final ModuleService moduleService;
    private final ModuleRepository modules;
    private final AuditPublisher audit;
    private final ObjectMapper objectMapper;

    public ModuleDeploymentService(ModuleDeploymentRepository repo, DeployerClient client, ModuleService moduleService,
            ModuleRepository modules, AuditPublisher audit, ObjectMapper objectMapper) {
        this.repo = repo;
        this.client = client;
        this.moduleService = moduleService;
        this.modules = modules;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    public DeployerStatusResponse status() {
        if (!client.isEnabled()) {
            return new DeployerStatusResponse(false, false,
                    "Module deployer is disabled. Start Olympus with docker-compose.deployer.yml to enable it.");
        }
        boolean ok = client.isHealthy();
        return new DeployerStatusResponse(true, ok, ok ? null : "module-deployer is configured but not reachable.");
    }

    @Transactional
    public List<DeploymentResponse> list() {
        List<ModuleDeploymentEntity> entities = repo.findAllByOrderBySlugAsc();
        Map<String, DeployerModuleState> live = fetchLiveMap();
        return entities.stream().map(e -> mergeAndSave(e, live.get(e.getSlug()))).toList();
    }

    @Transactional
    public DeploymentResponse get(String rawSlug) {
        String slug = validSlug(rawSlug);
        ModuleDeploymentEntity entity = load(slug);
        DeployerModuleState state = client.isEnabled() ? safeInspect(slug) : null;
        return mergeAndSave(entity, state);
    }

    @Transactional
    public DeploymentResponse deployGit(GitDeployRequest req) {
        if (req == null) {
            throw ApiException.badRequest("Deployment request is required");
        }
        String slug = validSlug(req.slug());
        String gitUrl = validHttpsUrl(req.gitUrl());
        String gitRef = blankToNull(req.gitRef());
        String baseOverride = validOptionalBaseUrl(req.baseUrlOverride());

        DeployerJobAck ack = client.deployGit(slug, gitUrl, gitRef, req.gitToken(), req.githubToken(), baseOverride);
        ModuleDeploymentEntity entity = repo.findBySlug(slug).orElseGet(() -> {
            ModuleDeploymentEntity created = new ModuleDeploymentEntity();
            created.setSlug(slug);
            created.setCreatedBy(actor());
            return created;
        });
        boolean updating = "UPDATE".equalsIgnoreCase(ack.action());
        entity.setSourceType(DeploymentSourceType.GIT);
        entity.setGitUrl(gitUrl);
        entity.setGitRef(gitRef);
        entity.setArchiveName(null);
        if (baseOverride != null) {
            entity.setBaseUrl(baseOverride);
        }
        entity.setStatus(updating ? DeploymentStatus.UPDATING : DeploymentStatus.INSTALLING);
        entity.setLastJobId(ack.jobId());
        entity.setLastError(null);
        entity.setUpdatedBy(actor());
        ModuleDeploymentEntity saved = repo.saveAndFlush(entity);
        recordAudit(saved, updating ? "UPDATE" : "INSTALL", Map.of("source", "GIT", "gitUrl", gitUrl));
        return DeploymentResponse.of(saved, List.of());
    }

    @Transactional
    public DeploymentResponse deployZip(String rawSlug, MultipartFile file, String githubToken,
            String baseUrlOverride) {
        String slug = validSlug(rawSlug);
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("ZIP archive is required");
        }
        if (file.getSize() > MAX_ZIP_BYTES) {
            throw ApiException.badRequest("ZIP archive exceeds maximum allowed size (128 MB)");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw ApiException.badRequest("Could not read uploaded ZIP archive");
        }
        if (bytes.length < 4 || bytes[0] != 0x50 || bytes[1] != 0x4B) {
            throw ApiException.badRequest("Uploaded file is not a valid ZIP archive");
        }
        String baseOverride = validOptionalBaseUrl(baseUrlOverride);
        DeployerJobAck ack = client.deployZip(slug, bytes, githubToken, baseOverride);

        String safeName = sanitizeFilename(file.getOriginalFilename());
        ModuleDeploymentEntity entity = repo.findBySlug(slug).orElseGet(() -> {
            ModuleDeploymentEntity created = new ModuleDeploymentEntity();
            created.setSlug(slug);
            created.setCreatedBy(actor());
            return created;
        });
        boolean updating = "UPDATE".equalsIgnoreCase(ack.action());
        entity.setSourceType(DeploymentSourceType.ZIP);
        entity.setArchiveName(safeName);
        if (baseOverride != null) {
            entity.setBaseUrl(baseOverride);
        }
        entity.setStatus(updating ? DeploymentStatus.UPDATING : DeploymentStatus.INSTALLING);
        entity.setLastJobId(ack.jobId());
        entity.setLastError(null);
        entity.setUpdatedBy(actor());
        ModuleDeploymentEntity saved = repo.saveAndFlush(entity);
        recordAudit(saved, updating ? "UPDATE" : "INSTALL", Map.of("source", "ZIP", "archiveName", safeName));
        return DeploymentResponse.of(saved, List.of());
    }

    @Transactional
    public DeploymentResponse updateGit(String rawSlug, UpdateDeployRequest req) {
        String slug = validSlug(rawSlug);
        ModuleDeploymentEntity entity = load(slug);
        if (entity.getSourceType() != DeploymentSourceType.GIT || entity.getGitUrl() == null) {
            throw ApiException.badRequest("Module '" + slug + "' was installed from ZIP; upload a new ZIP to update it");
        }
        String ref = req != null && blankToNull(req.gitRef()) != null ? blankToNull(req.gitRef()) : entity.getGitRef();
        String baseOverride = req != null ? validOptionalBaseUrl(req.baseUrlOverride()) : null;
        DeployerJobAck ack = client.deployGit(slug, entity.getGitUrl(), ref,
                req != null ? req.gitToken() : null,
                req != null ? req.githubToken() : null,
                baseOverride);
        entity.setGitRef(ref);
        if (baseOverride != null) {
            entity.setBaseUrl(baseOverride);
        }
        entity.setStatus(DeploymentStatus.UPDATING);
        entity.setLastJobId(ack.jobId());
        entity.setLastError(null);
        entity.setUpdatedBy(actor());
        ModuleDeploymentEntity saved = repo.saveAndFlush(entity);
        recordAudit(saved, "UPDATE", Map.of("source", "GIT", "gitUrl", entity.getGitUrl()));
        return DeploymentResponse.of(saved, List.of());
    }

    @Transactional
    public DeploymentResponse start(String rawSlug) {
        String slug = validSlug(rawSlug);
        ModuleDeploymentEntity entity = load(slug);
        DeployerModuleState state = client.start(slug);
        entity.setUpdatedBy(actor());
        DeploymentResponse resp = mergeAndSave(entity, state);
        recordAudit(entity, "START", Map.of("status", resp.status().name()));
        return resp;
    }

    @Transactional
    public DeploymentResponse stop(String rawSlug) {
        String slug = validSlug(rawSlug);
        ModuleDeploymentEntity entity = load(slug);
        DeployerModuleState state = client.stop(slug);
        entity.setUpdatedBy(actor());
        DeploymentResponse resp = mergeAndSave(entity, state);
        recordAudit(entity, "STOP", Map.of("status", resp.status().name()));
        return resp;
    }

    @Transactional
    public void uninstall(String rawSlug, boolean purgeData, String confirm, boolean unregisterModule) {
        String slug = validSlug(rawSlug);
        ModuleDeploymentEntity entity = load(slug);
        if (purgeData && !slug.equals(confirm)) {
            throw ApiException.badRequest("Purging module data requires confirm='" + slug + "'");
        }
        client.uninstall(slug, purgeData);
        UUID linkedModuleId = entity.getModuleId();
        repo.delete(entity);
        if (unregisterModule && linkedModuleId != null && modules.existsById(linkedModuleId)) {
            moduleService.delete(linkedModuleId);
        }
        recordAudit(entity, "UNINSTALL", Map.of("purgeData", purgeData, "unregisterModule", unregisterModule));
    }

    public DeploymentLogsResponse logs(String rawSlug, String source, int tail) {
        String slug = validSlug(rawSlug);
        load(slug);
        String normalizedSource = "runtime".equalsIgnoreCase(source) ? "runtime" : "job";
        int clampedTail = Math.min(Math.max(tail, 10), 2000);
        DeployerLogsPayload payload = client.logs(slug, normalizedSource, clampedTail);
        return new DeploymentLogsResponse(slug, payload.source(), payload.status(), payload.jobId(),
                payload.error(), payload.logs() == null ? "" : payload.logs());
    }

    /** Registers (or refreshes the manifest of) the hosted module inside the Olympus catalog. */
    @Transactional
    public ModuleResponse syncRegister(String rawSlug) {
        String slug = validSlug(rawSlug);
        ModuleDeploymentEntity entity = load(slug);
        DeployerModuleState state = safeInspect(slug);
        if (state != null) {
            mergeIntoEntity(entity, state);
        }
        if (entity.getBaseUrl() == null || entity.getBaseUrl().isBlank()) {
            throw ApiException.badRequest("Base URL for module '" + slug
                    + "' is not known yet. Wait for installation to finish or set a Base URL override.");
        }
        ModuleResponse result;
        if (entity.getModuleId() != null && modules.existsById(entity.getModuleId())) {
            result = moduleService.refreshManifest(entity.getModuleId());
        } else {
            Optional<UUID> existing = modules.findByModuleKey(slug).map(m -> m.getId());
            if (existing.isPresent()) {
                result = moduleService.refreshManifest(existing.get());
            } else {
                ModuleRequest req = new ModuleRequest(null, null, null, null, entity.getBaseUrl(),
                        null, null, null, null, true, null, null, null, null, true);
                result = moduleService.create(req);
            }
        }
        entity.setModuleId(result.id());
        entity.setUpdatedBy(actor());
        repo.saveAndFlush(entity);
        recordAudit(entity, "SYNC_REGISTER", Map.of("moduleId", result.id().toString(), "baseUrl", entity.getBaseUrl()));
        return result;
    }

    private ModuleDeploymentEntity load(String slug) {
        return repo.findBySlug(slug).orElseThrow(() -> ApiException.notFound("Module deployment '" + slug + "'"));
    }

    private Map<String, DeployerModuleState> fetchLiveMap() {
        if (!client.isEnabled()) {
            return Map.of();
        }
        try {
            List<DeployerModuleState> all = client.listModules();
            return all == null ? Map.of()
                    : all.stream().collect(Collectors.toMap(DeployerModuleState::slug, s -> s, (a, b) -> b));
        } catch (ApiException ex) {
            return Map.of();
        }
    }

    private DeployerModuleState safeInspect(String slug) {
        try {
            return client.inspectModule(slug);
        } catch (ApiException ex) {
            return null;
        }
    }

    private DeploymentResponse mergeAndSave(ModuleDeploymentEntity entity, DeployerModuleState state) {
        List<ContainerStateDto> containers = List.of();
        if (state != null) {
            boolean changed = mergeIntoEntity(entity, state);
            if (changed) {
                repo.saveAndFlush(entity);
            }
            if (state.containers() != null) {
                containers = state.containers();
            }
        }
        return DeploymentResponse.of(entity, containers);
    }

    private boolean mergeIntoEntity(ModuleDeploymentEntity entity, DeployerModuleState state) {
        boolean changed = false;
        DeploymentStatus next = resolveStatus(state);
        if (next != null && next != entity.getStatus()) {
            entity.setStatus(next);
            changed = true;
        }
        if (state.lastJob() != null) {
            if (state.lastJob().baseUrl() != null && !state.lastJob().baseUrl().isBlank()
                    && !state.lastJob().baseUrl().equals(entity.getBaseUrl())) {
                entity.setBaseUrl(state.lastJob().baseUrl());
                changed = true;
            }
            String err = state.lastJob().error();
            if (err != null && !err.equals(entity.getLastError())) {
                entity.setLastError(err.length() > 2000 ? err.substring(0, 2000) : err);
                changed = true;
            } else if (err == null && "SUCCEEDED".equalsIgnoreCase(state.lastJob().status())
                    && entity.getLastError() != null) {
                entity.setLastError(null);
                changed = true;
            }
        }
        return changed;
    }

    static DeploymentStatus resolveStatus(DeployerModuleState state) {
        if (state.lastJob() != null && "FAILED".equalsIgnoreCase(state.lastJob().status())
                && !"RUNNING".equalsIgnoreCase(state.runtimeStatus())) {
            return DeploymentStatus.FAILED;
        }
        if (state.runtimeStatus() == null) {
            return DeploymentStatus.UNKNOWN;
        }
        return switch (state.runtimeStatus().toUpperCase(Locale.ROOT)) {
            case "INSTALLING" -> DeploymentStatus.INSTALLING;
            case "UPDATING" -> DeploymentStatus.UPDATING;
            case "RUNNING" -> DeploymentStatus.RUNNING;
            case "STOPPED" -> DeploymentStatus.STOPPED;
            default -> DeploymentStatus.UNKNOWN;
        };
    }

    static String validSlug(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!SLUG.matcher(s).matches()) {
            throw ApiException.badRequest("Invalid module slug: use 2-40 lowercase letters, digits and hyphens");
        }
        return s;
    }

    static String validHttpsUrl(String raw) {
        String s = blankToNull(raw);
        if (s == null) {
            throw ApiException.badRequest("Git repository URL is required");
        }
        try {
            URI uri = URI.create(s);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                throw ApiException.badRequest("Git URL must be https:// without embedded credentials");
            }
            return s;
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Invalid Git URL");
        }
    }

    static String validOptionalBaseUrl(String raw) {
        String s = blankToNull(raw);
        if (s == null) {
            return null;
        }
        try {
            URI uri = URI.create(s);
            String scheme = uri.getScheme();
            if ((!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) || uri.getHost() == null) {
                throw ApiException.badRequest("Base URL must be an http(s) URL");
            }
            return s.replaceAll("/+$", "");
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Invalid Base URL");
        }
    }

    private static String sanitizeFilename(String name) {
        if (name == null || name.isBlank()) {
            return "module.zip";
        }
        String base = name.replace('\\', '/');
        int idx = base.lastIndexOf('/');
        String clean = (idx >= 0 ? base.substring(idx + 1) : base).replaceAll("[^A-Za-z0-9._-]", "_");
        return clean.isBlank() ? "module.zip" : clean.substring(0, Math.min(clean.length(), 255));
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private void recordAudit(ModuleDeploymentEntity entity, String action, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("slug", entity.getSlug());
        details.putAll(extra);
        String json;
        try {
            json = objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException ex) {
            json = details.toString();
        }
        audit.record(SERVICE, ENTITY, entity.getId(), action, json);
    }

    private static String actor() {
        return CurrentUser.find().map(OlympusPrincipal::username).orElse("system");
    }
}
