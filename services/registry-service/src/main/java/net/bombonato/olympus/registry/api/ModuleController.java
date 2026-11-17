package net.bombonato.olympus.registry.api;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.registry.api.dto.Manifest;
import net.bombonato.olympus.registry.api.dto.ManifestPreviewRequest;
import net.bombonato.olympus.registry.api.dto.ModuleRequest;
import net.bombonato.olympus.registry.api.dto.ModuleResponse;
import net.bombonato.olympus.registry.service.ModuleService;

@RestController
@RequestMapping("/modules")
public class ModuleController {

    private final ModuleService service;

    public ModuleController(ModuleService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("@perm.has('MODULE_LIST')")
    public List<ModuleResponse> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.has('MODULE_LIST')")
    public ModuleResponse get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/manifest-preview")
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public Manifest preview(@Valid @RequestBody ManifestPreviewRequest request) {
        return service.preview(request.baseUrl());
    }

    @PostMapping
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public ResponseEntity<ModuleResponse> create(@RequestBody ModuleRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public ModuleResponse update(@PathVariable UUID id, @RequestBody ModuleRequest request) {
        return service.update(id, request);
    }

    @PatchMapping("/{id}/enable")
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public ModuleResponse enable(@PathVariable UUID id) {
        return service.setEnabled(id, true);
    }

    @PatchMapping("/{id}/disable")
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public ModuleResponse disable(@PathVariable UUID id) {
        return service.setEnabled(id, false);
    }

    @PostMapping("/{id}/refresh-manifest")
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public ModuleResponse refreshManifest(@PathVariable UUID id) {
        return service.refreshManifest(id);
    }

    @PostMapping("/{id}/health-check")
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public ModuleResponse healthCheck(@PathVariable UUID id) {
        return service.healthCheck(id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@perm.has('MODULE_MANAGE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
