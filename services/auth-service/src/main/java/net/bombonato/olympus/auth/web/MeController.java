package net.bombonato.olympus.auth.web;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import net.bombonato.olympus.auth.api.AccessibleTenant;
import net.bombonato.olympus.auth.api.ChangePasswordRequest;
import net.bombonato.olympus.auth.api.Me;
import net.bombonato.olympus.auth.api.UpdateMeRequest;
import net.bombonato.olympus.auth.service.MeService;

@RestController
@RequestMapping("/me")
@PreAuthorize("isAuthenticated()")
public class MeController {

    private final MeService me;

    public MeController(MeService me) {
        this.me = me;
    }

    @GetMapping
    public Me current() {
        return me.current();
    }

    /** Tenants the caller may switch to (authorized ∪ descendants, effectively active; every tenant for root). */
    @GetMapping("/tenants")
    public List<AccessibleTenant> tenants() {
        return me.tenants();
    }

    @PutMapping
    public Me update(@Valid @RequestBody UpdateMeRequest request) {
        return me.update(request);
    }

    @PostMapping("/password")
    public ResponseEntity<Void> password(@Valid @RequestBody ChangePasswordRequest request) {
        me.changePassword(request.currentPassword(), request.newPassword());
        return ResponseEntity.noContent().build();
    }
}
