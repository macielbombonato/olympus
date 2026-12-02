package net.bombonato.olympus.auth.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import net.bombonato.olympus.auth.api.SsoProviderRequest;
import net.bombonato.olympus.auth.api.SsoProviderResponse;
import net.bombonato.olympus.auth.sso.SsoProviderService;

/** SSO provider administration. {@code SSO_GLOBAL_MANAGE} for global providers is enforced by the service (403). */
@RestController
@RequestMapping("/sso/providers")
public class SsoProviderController {

    private final SsoProviderService providers;

    public SsoProviderController(SsoProviderService providers) {
        this.providers = providers;
    }

    @GetMapping
    @PreAuthorize("@perm.has('SSO_MANAGE')")
    public List<SsoProviderResponse> list() {
        return providers.list();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.has('SSO_MANAGE')")
    public SsoProviderResponse get(@PathVariable UUID id) {
        return providers.get(id);
    }

    @PostMapping
    @PreAuthorize("@perm.has('SSO_MANAGE')")
    public SsoProviderResponse create(@Valid @RequestBody SsoProviderRequest request) {
        return providers.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("@perm.has('SSO_MANAGE')")
    public SsoProviderResponse update(@PathVariable UUID id, @Valid @RequestBody SsoProviderRequest request) {
        return providers.update(id, request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@perm.has('SSO_MANAGE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        providers.delete(id);
        return ResponseEntity.noContent().build();
    }
}
