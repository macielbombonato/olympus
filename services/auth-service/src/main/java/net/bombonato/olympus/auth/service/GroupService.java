package net.bombonato.olympus.auth.service;

import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.api.GroupRequest;
import net.bombonato.olympus.auth.api.GroupResponse;
import net.bombonato.olympus.auth.api.UserResponse;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.repo.GroupRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.PrivilegeGuard;
import net.bombonato.olympus.auth.support.Pages;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.common.web.PageResponse;

@Service
public class GroupService {

    private static final String SERVICE = "auth-service";

    private final GroupRepository groups;
    private final UserRepository users;
    private final PrivilegeGuard privilege;
    private final PermissionResolver permissions;
    private final AuditPublisher audit;

    public GroupService(GroupRepository groups, UserRepository users, PrivilegeGuard privilege,
            PermissionResolver permissions, AuditPublisher audit) {
        this.groups = groups;
        this.users = users;
        this.privilege = privilege;
        this.permissions = permissions;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResponse<GroupResponse> list(int page, int size, String q) {
        var result = groups.search(Pages.like(q), Pages.of(page, size, Sort.by("name")));
        return PageResponse.of(result, this::toResponse);
    }

    @Transactional(readOnly = true)
    public List<GroupResponse> all() {
        return groups.findAllByOrderByNameAsc().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public GroupResponse get(java.util.UUID id) {
        return toResponse(require(id));
    }

    @Transactional(readOnly = true)
    public List<UserResponse> members(java.util.UUID id) {
        require(id);
        return users.findMembers(id).stream()
                .map(user -> Views.user(user, permissions.resolve(user)))
                .toList();
    }

    @Transactional
    public GroupResponse create(GroupRequest request) {
        String name = request.name().trim();
        if (groups.findByName(name).isPresent()) {
            throw ApiException.conflict("Group name already exists");
        }
        List<String> perms = Texts.permissions(request.permissions());
        privilege.assertMayGrant(CurrentUser.get(), perms, java.util.Set.of(), false);
        PermissionGroup group = new PermissionGroup();
        group.setName(name);
        group.setDescription(Texts.trimToNull(request.description()));
        group.setStatus(RecordStatus.ACTIVE);
        group.setRoot(false);
        group.setSystemGroup(false);
        group.setCreatedBy(CurrentUser.get().username());
        group.getPermissions().addAll(perms);
        groups.save(group);
        audit.record(SERVICE, "Group", group.getId(), "CREATE", "name=" + name);
        return toResponse(group);
    }

    @Transactional
    public GroupResponse update(java.util.UUID id, GroupRequest request) {
        PermissionGroup group = require(id);
        String name = request.name().trim();
        if (group.isSystemGroup() && !group.getName().equals(name)) {
            throw ApiException.forbidden("Root Group cannot be renamed");
        }
        if (groups.existsByNameAndIdNot(name, group.getId())) {
            throw ApiException.conflict("Group name already exists");
        }
        List<String> perms = Texts.permissions(request.permissions());
        privilege.assertMayGrant(CurrentUser.get(), perms, group.getPermissions(), false);
        group.setName(name);
        group.setDescription(Texts.trimToNull(request.description()));
        group.setUpdatedBy(CurrentUser.get().username());
        group.getPermissions().clear();
        group.getPermissions().addAll(perms);
        audit.record(SERVICE, "Group", group.getId(), "UPDATE", "name=" + name);
        return toResponse(group);
    }

    @Transactional
    public GroupResponse lock(java.util.UUID id) {
        PermissionGroup group = require(id);
        if (group.isSystemGroup()) {
            throw ApiException.forbidden("Root Group cannot be locked");
        }
        group.setStatus(RecordStatus.LOCKED);
        group.setUpdatedBy(CurrentUser.get().username());
        audit.record(SERVICE, "Group", group.getId(), "LOCK", "name=" + group.getName());
        return toResponse(group);
    }

    @Transactional
    public GroupResponse unlock(java.util.UUID id) {
        PermissionGroup group = require(id);
        group.setStatus(RecordStatus.ACTIVE);
        group.setUpdatedBy(CurrentUser.get().username());
        audit.record(SERVICE, "Group", group.getId(), "UNLOCK", "name=" + group.getName());
        return toResponse(group);
    }

    @Transactional
    public void delete(java.util.UUID id) {
        PermissionGroup group = require(id);
        if (group.isSystemGroup()) {
            throw ApiException.forbidden("Root Group cannot be deleted");
        }
        audit.record(SERVICE, "Group", group.getId(), "DELETE", "name=" + group.getName());
        group.getPermissions().clear();
        groups.delete(group);
    }

    private PermissionGroup require(java.util.UUID id) {
        return groups.findById(id).orElseThrow(() -> ApiException.notFound("Group"));
    }

    private GroupResponse toResponse(PermissionGroup group) {
        return Views.group(group, users.countMembers(group.getId()));
    }
}
