package net.bombonato.olympus.auth.security;

import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;

/**
 * Effective access of a user.
 * Root is {@code systemUser} or membership of any ACTIVE group flagged root.
 * Permissions are the union of direct grants and every ACTIVE group's permissions. LOCKED groups contribute nothing.
 */
public final class PermissionResolver {

    public EffectivePermissions resolve(boolean systemUser, Collection<String> direct, Collection<GroupAccess> groups) {
        TreeSet<String> permissions = new TreeSet<>();
        if (direct != null) {
            for (String permission : direct) {
                if (permission != null && !permission.isBlank()) {
                    permissions.add(permission);
                }
            }
        }
        boolean root = systemUser;
        if (groups != null) {
            for (GroupAccess group : groups) {
                if (group == null || !RecordStatus.ACTIVE.name().equals(group.status())) {
                    continue;
                }
                if (group.root()) {
                    root = true;
                }
                if (group.permissions() != null) {
                    for (String permission : group.permissions()) {
                        if (permission != null && !permission.isBlank()) {
                            permissions.add(permission);
                        }
                    }
                }
            }
        }
        return new EffectivePermissions(root, permissions);
    }

    public EffectivePermissions resolve(AppUser user) {
        List<GroupAccess> groups = user.getGroups() == null
                ? List.of()
                : user.getGroups().stream().map(PermissionResolver::group).toList();
        return resolve(user.isSystemUser(), user.getPermissions(), groups);
    }

    private static GroupAccess group(PermissionGroup group) {
        String status = group.getStatus() == null ? null : group.getStatus().name();
        return new GroupAccess(status, group.isRoot(), group.getPermissions());
    }
}
