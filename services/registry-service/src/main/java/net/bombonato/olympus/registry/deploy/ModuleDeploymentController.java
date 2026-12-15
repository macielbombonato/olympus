package net.bombonato.olympus.registry.deploy;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeployerStatusResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeploymentLogsResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.DeploymentResponse;
import net.bombonato.olympus.registry.deploy.DeployDtos.GitDeployRequest;
import net.bombonato.olympus.registry.deploy.DeployDtos.UpdateDeployRequest;

/**
 * Hosted module deployment endpoints. Every endpoint requires {@code MODULE_DEPLOY} ({@code platformLevel = true},
 * granted only to {@code rootuser} / {@code Root Group} by default; other users need an explicit grant).
 */
@RestController
@RequestMapping("/deployments")
public class ModuleDeploymentController {

    private final ModuleDeploymentService service;

    public ModuleDeploymentController(ModuleDeploymentService service) {
        this.service = service;
    }

    @GetMapping("/status")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public DeployerStatusResponse status() {
        return service.status();
    }

    @GetMapping
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public List<DeploymentResponse> list() {
        return service.list();
    }

    @GetMapping("/{slug}")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public DeploymentResponse get(@PathVariable String slug) {
        return service.get(slug);
    }

    @PostMapping("/git")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public ResponseEntity<DeploymentResponse> deployGit(@RequestBody GitDeployRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.deployGit(request));
    }

    @PostMapping(value = "/zip", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public ResponseEntity<DeploymentResponse> deployZip(
            @RequestParam("slug") String slug,
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "githubToken", required = false) String githubToken,
            @RequestParam(value = "baseUrlOverride", required = false) String baseUrlOverride) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(service.deployZip(slug, file, githubToken, baseUrlOverride));
    }

    @PostMapping("/{slug}/update")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public ResponseEntity<DeploymentResponse> updateGit(@PathVariable String slug,
            @RequestBody(required = false) UpdateDeployRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.updateGit(slug, request));
    }

    @PostMapping("/{slug}/start")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public DeploymentResponse start(@PathVariable String slug) {
        return service.start(slug);
    }

    @PostMapping("/{slug}/stop")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public DeploymentResponse stop(@PathVariable String slug) {
        return service.stop(slug);
    }

    @DeleteMapping("/{slug}")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public ResponseEntity<Void> uninstall(
            @PathVariable String slug,
            @RequestParam(value = "purgeData", defaultValue = "false") boolean purgeData,
            @RequestParam(value = "confirm", required = false) String confirm,
            @RequestParam(value = "unregisterModule", defaultValue = "true") boolean unregisterModule) {
        service.uninstall(slug, purgeData, confirm, unregisterModule);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{slug}/logs")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public DeploymentLogsResponse logs(
            @PathVariable String slug,
            @RequestParam(value = "source", defaultValue = "job") String source,
            @RequestParam(value = "tail", defaultValue = "200") int tail) {
        return service.logs(slug, source, tail);
    }

    @PostMapping("/{slug}/sync-register")
    @PreAuthorize("@perm.has('MODULE_DEPLOY')")
    public ModuleResponse syncRegister(@PathVariable String slug) {
        return service.syncRegister(slug);
    }
}
