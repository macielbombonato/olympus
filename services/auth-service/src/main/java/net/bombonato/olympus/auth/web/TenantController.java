package net.bombonato.olympus.auth.web;

import java.util.List;
import java.util.UUID;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import net.bombonato.olympus.auth.api.PublicTenantResponse;
import net.bombonato.olympus.auth.api.TenantRequest;
import net.bombonato.olympus.auth.api.TenantResponse;
import net.bombonato.olympus.auth.service.TenantService;
import net.bombonato.olympus.common.web.PageResponse;

@RestController
@RequestMapping("/tenants")
public class TenantController {

    private final TenantService tenants;

    public TenantController(TenantService tenants) {
        this.tenants = tenants;
    }

    /** Public: {@code {appName, paletteId, iconId}} of {@code ?tenant=<key>} (404 if unknown or locked) or the default tenant. */
    @GetMapping("/public/branding")
    public PublicTenantResponse branding(@RequestParam(required = false) String tenant) {
        return tenants.publicBranding(tenant);
    }

    @GetMapping
    @PreAuthorize("@perm.has('TENANT_LIST')")
    public PageResponse<TenantResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q) {
        return tenants.list(page, size, q);
    }

    /** Active tenants only (move-user select and the header switcher). Administration uses {@link #list}. */
    @GetMapping("/all")
    @PreAuthorize("@perm.has('TENANT_LIST')")
    public List<TenantResponse> all() {
        return tenants.all();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.has('TENANT_LIST')")
    public TenantResponse get(@PathVariable UUID id) {
        return tenants.get(id);
    }

    @PostMapping
    @PreAuthorize("@perm.has('TENANT_CREATE')")
    public TenantResponse create(@Valid @RequestBody TenantRequest request) {
        return tenants.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("@perm.has('TENANT_EDIT')")
    public TenantResponse update(@PathVariable UUID id, @Valid @RequestBody TenantRequest request) {
        return tenants.update(id, request);
    }

    @PatchMapping("/{id}/lock")
    @PreAuthorize("@perm.has('TENANT_EDIT')")
    public TenantResponse lock(@PathVariable UUID id) {
        return tenants.lock(id);
    }

    @PatchMapping("/{id}/unlock")
    @PreAuthorize("@perm.has('TENANT_EDIT')")
    public TenantResponse unlock(@PathVariable UUID id) {
        return tenants.unlock(id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@perm.has('TENANT_REMOVE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        tenants.delete(id);
        return ResponseEntity.noContent().build();
    }
}
