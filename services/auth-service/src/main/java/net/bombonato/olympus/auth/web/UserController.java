package net.bombonato.olympus.auth.web;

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

import net.bombonato.olympus.auth.api.AdminPasswordRequest;
import net.bombonato.olympus.auth.api.CreateUserRequest;
import net.bombonato.olympus.auth.api.UpdateUserRequest;
import net.bombonato.olympus.auth.api.UserResponse;
import net.bombonato.olympus.auth.service.UserService;
import net.bombonato.olympus.common.web.PageResponse;

@RestController
@RequestMapping("/users")
public class UserController {

    private final UserService users;

    public UserController(UserService users) {
        this.users = users;
    }

    @GetMapping
    @PreAuthorize("@perm.has('USER_LIST')")
    public PageResponse<UserResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean allTenants) {
        return users.list(page, size, q, allTenants);
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.has('USER_VIEW')")
    public UserResponse get(@PathVariable UUID id) {
        return users.get(id);
    }

    @PostMapping
    @PreAuthorize("@perm.has('USER_CREATE')")
    public UserResponse create(@Valid @RequestBody CreateUserRequest request) {
        return users.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("@perm.has('USER_EDIT')")
    public UserResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateUserRequest request) {
        return users.update(id, request);
    }

    @PutMapping("/{id}/password")
    @PreAuthorize("@perm.has('USER_EDIT')")
    public ResponseEntity<Void> password(@PathVariable UUID id, @Valid @RequestBody AdminPasswordRequest request) {
        users.changePassword(id, request.newPassword());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/lock")
    @PreAuthorize("@perm.has('USER_LOCK')")
    public UserResponse lock(@PathVariable UUID id) {
        return users.lock(id);
    }

    @PatchMapping("/{id}/unlock")
    @PreAuthorize("@perm.has('USER_LOCK')")
    public UserResponse unlock(@PathVariable UUID id) {
        return users.unlock(id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@perm.has('USER_REMOVE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        users.delete(id);
        return ResponseEntity.noContent().build();
    }
}
