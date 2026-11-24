package net.bombonato.olympus.auth.tenancy;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.security.EffectivePermissions;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.common.security.CorePermission;

/**
 * The single rule of which tenants a user may enter (login, refresh, switch, session reissue, {@code /me},
 * selectors and validations all go through here):
 * <pre>
 * accessible = effectivelyActive ∩ (root or TENANT_MANAGER ? every tenant
 *                                   : directly authorized (home + user_tenant) ∪ their descendants)
 * </pre>
 * Inheritance only flows downwards: access to a master grants its children, never the master or the siblings of a
 * tenant the user was authorized to.
 */
@Service
public class TenantAccessService {

    private final TenantRepository tenants;
    private final PermissionResolver permissions;

    public TenantAccessService(TenantRepository tenants, PermissionResolver permissions) {
        this.tenants = tenants;
        this.permissions = permissions;
    }

    @Transactional(readOnly = true)
    public TenantHierarchy hierarchy() {
        return TenantHierarchy.of(tenants.findAll());
    }

    /** Root and {@code TENANT_MANAGER} may enter every effectively active tenant. */
    public static boolean seesAllTenants(EffectivePermissions access) {
        return access.root() || access.permissions().contains(CorePermission.TENANT_MANAGER.name());
    }

    /** Tenants granted to the user by name: the home tenant plus every {@code user_tenant} row. */
    public static Set<UUID> directTenantIds(AppUser user) {
        Set<UUID> ids = new HashSet<>();
        if (user.getTenant() != null) {
            ids.add(user.getTenant().getId());
        }
        if (user.getAuthorizedTenants() != null) {
            for (Tenant tenant : user.getAuthorizedTenants()) {
                ids.add(tenant.getId());
            }
        }
        return ids;
    }

    /** Tenants the user may enter right now, in tree order (masters followed by their children). */
    @Transactional(readOnly = true)
    public List<TenantHierarchy.Node> accessible(AppUser user) {
        TenantHierarchy tree = hierarchy();
        boolean all = seesAllTenants(permissions.resolve(user));
        Set<UUID> allowed = all ? Set.of() : tree.withDescendants(directTenantIds(user));
        return tree.treeOrder().stream()
                .filter(node -> all || allowed.contains(node.tenant().getId()))
                .filter(node -> tree.isEffectivelyActive(node.tenant().getId()))
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean canAccess(AppUser user, UUID tenantId) {
        return canAccess(user, tenantId, hierarchy());
    }

    public boolean canAccess(AppUser user, UUID tenantId, TenantHierarchy tree) {
        if (tenantId == null || !tree.isEffectivelyActive(tenantId)) {
            return false;
        }
        if (seesAllTenants(permissions.resolve(user))) {
            return true;
        }
        Set<UUID> direct = directTenantIds(user);
        return direct.contains(tenantId) || tree.ancestors(tenantId).stream().anyMatch(t -> direct.contains(t.getId()));
    }
}
