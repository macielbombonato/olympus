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

import net.bombonato.olympus.auth.api.GroupRequest;
import net.bombonato.olympus.auth.api.GroupResponse;
import net.bombonato.olympus.auth.api.UserResponse;
import net.bombonato.olympus.auth.service.GroupService;
import net.bombonato.olympus.common.web.PageResponse;

@RestController
@RequestMapping("/groups")
public class GroupController {

    private final GroupService groups;

    public GroupController(GroupService groups) {
        this.groups = groups;
    }

    @GetMapping
    @PreAuthorize("@perm.has('GROUP_LIST')")
    public PageResponse<GroupResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q) {
        return groups.list(page, size, q);
    }

    @GetMapping("/all")
    @PreAuthorize("@perm.has('GROUP_LIST')")
    public List<GroupResponse> all() {
        return groups.all();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@perm.has('GROUP_LIST')")
    public GroupResponse get(@PathVariable UUID id) {
        return groups.get(id);
    }

    @GetMapping("/{id}/members")
    @PreAuthorize("@perm.has('GROUP_LIST')")
    public List<UserResponse> members(@PathVariable UUID id) {
        return groups.members(id);
    }

    @PostMapping
    @PreAuthorize("@perm.has('GROUP_CREATE')")
    public GroupResponse create(@Valid @RequestBody GroupRequest request) {
        return groups.create(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("@perm.has('GROUP_EDIT')")
    public GroupResponse update(@PathVariable UUID id, @Valid @RequestBody GroupRequest request) {
        return groups.update(id, request);
    }

    @PatchMapping("/{id}/lock")
    @PreAuthorize("@perm.has('GROUP_EDIT')")
    public GroupResponse lock(@PathVariable UUID id) {
        return groups.lock(id);
    }

    @PatchMapping("/{id}/unlock")
    @PreAuthorize("@perm.has('GROUP_EDIT')")
    public GroupResponse unlock(@PathVariable UUID id) {
        return groups.unlock(id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@perm.has('GROUP_REMOVE')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        groups.delete(id);
        return ResponseEntity.noContent().build();
    }
}
