package net.bombonato.olympus.auth.seed;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.GroupRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PasswordPolicy;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.common.security.CorePermission;

/**
 * Idempotent bootstrap of the default tenant, Root Group, rootuser, and two example groups.
 * An existing rootuser password is never overwritten.
 */
@Component("rootSeeder")
@DependsOn("startupGuard")
@Order(100)
public class RootSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RootSeeder.class);
    static final String ROOT_USER = "rootuser";
    static final String ROOT_GROUP = "Root Group";
    static final String ADMINISTRATORS = "Administrators";
    static final String USERS = "Users";

    private final TenantRepository tenants;
    private final GroupRepository groups;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AuthProperties props;

    public RootSeeder(TenantRepository tenants, GroupRepository groups, UserRepository users,
            PasswordEncoder encoder, AuthProperties props) {
        this.tenants = tenants;
        this.groups = groups;
        this.users = users;
        this.encoder = encoder;
        this.props = props;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Tenant tenant = ensureTenant();
        PermissionGroup root = ensureRootGroup();
        ensureAdministrators();
        ensureUsers();
        ensureRootUser(tenant, root);
    }

    private Tenant ensureTenant() {
        String key = Texts.lower(props.getDefaultTenant());
        if (key == null) {
            key = "default";
        }
        String tenantKey = key;
        return tenants.findByKey(tenantKey).orElseGet(() -> {
            Tenant tenant = new Tenant();
            tenant.setKey(tenantKey);
            tenant.setName("Default");
            tenant.setStatus(RecordStatus.ACTIVE);
            tenant.setCreatedBy("system");
            tenants.save(tenant);
            log.info("Created default tenant {}", tenantKey);
            return tenant;
        });
    }

    private PermissionGroup ensureRootGroup() {
        PermissionGroup group = groups.findByName(ROOT_GROUP).orElse(null);
        if (group == null) {
            group = new PermissionGroup();
            group.setName(ROOT_GROUP);
            group.setDescription("Platform root. Membership bypasses permission checks.");
            group.setRoot(true);
            group.setSystemGroup(true);
            group.setStatus(RecordStatus.ACTIVE);
            group.setCreatedBy("system");
            groups.save(group);
            return group;
        }
        boolean dirty = false;
        if (!group.isRoot()) {
            group.setRoot(true);
            dirty = true;
        }
        if (!group.isSystemGroup()) {
            group.setSystemGroup(true);
            dirty = true;
        }
        if (dirty) {
            groups.save(group);
        }
        return group;
    }

    private void ensureAdministrators() {
        PermissionGroup group = groups.findByName(ADMINISTRATORS).orElse(null);
        boolean dirty = false;
        if (group == null) {
            group = new PermissionGroup();
            group.setName(ADMINISTRATORS);
            group.setDescription("All core platform permissions except platform-level backup/restore.");
            group.setStatus(RecordStatus.ACTIVE);
            group.setCreatedBy("system");
            dirty = true;
        }
        for (CorePermission permission : CorePermission.values()) {
            if (!permission.platformLevel() && group.getPermissions().add(permission.name())) {
                dirty = true;
            }
        }
        if (dirty) {
            groups.save(group);
        }
    }

    private void ensureUsers() {
        if (groups.findByName(USERS).isPresent()) {
            return;
        }
        PermissionGroup group = new PermissionGroup();
        group.setName(USERS);
        group.setDescription("Authenticated users without extra permissions.");
        group.setStatus(RecordStatus.ACTIVE);
        group.setCreatedBy("system");
        groups.save(group);
    }

    private void ensureRootUser(Tenant tenant, PermissionGroup root) {
        AppUser existing = users.findByUsername(ROOT_USER).orElse(null);
        if (existing != null) {
            boolean dirty = false;
            if (!existing.isSystemUser()) {
                existing.setSystemUser(true);
                dirty = true;
            }
            boolean member = existing.getGroups().stream().anyMatch(group -> root.getId().equals(group.getId()));
            if (!member) {
                existing.getGroups().add(root);
                dirty = true;
            }
            if (dirty) {
                users.save(existing);
            }
            return;
        }
        String email = Texts.lower(props.getRootEmail());
        if (email == null) {
            email = "root@olympus.local";
        }
        PasswordPolicy.check(props.getRootPassword());
        AppUser user = new AppUser();
        user.setTenant(tenant);
        user.setUsername(ROOT_USER);
        user.setEmail(email);
        user.setName("Root User");
        user.setPasswordHash(encoder.encode(props.getRootPassword()));
        user.setSystemUser(true);
        user.setStatus(RecordStatus.ACTIVE);
        user.setLocale("en");
        user.setCreatedBy("system");
        user.getGroups().add(root);
        user.getAuthorizedTenants().add(tenant);
        users.save(user);
        log.info("Created rootuser in tenant {}", tenant.getKey());
    }
}
