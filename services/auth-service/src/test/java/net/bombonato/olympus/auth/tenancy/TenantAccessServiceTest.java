package net.bombonato.olympus.auth.tenancy;

import static net.bombonato.olympus.auth.tenancy.TenantHierarchyTest.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.security.EffectivePermissions;
import net.bombonato.olympus.auth.security.PermissionResolver;

class TenantAccessServiceTest {

    private final TenantRepository tenants = mock(TenantRepository.class);
    private final TenantAccessService access = new TenantAccessService(tenants, new PermissionResolver());
    private final Tenant home = tenant("default", null);
    private final Tenant acme = tenant("acme", null);
    private final Tenant brazil = tenant("brazil", acme);
    private final Tenant sao = tenant("saopaulo", brazil);
    private final Tenant argentina = tenant("argentina", acme);
    private final Tenant other = tenant("other", null);

    @BeforeEach
    void setUp() {
        when(tenants.findAll()).thenAnswer(inv -> List.of(home, acme, brazil, sao, argentina, other));
    }

    private AppUser user(Tenant homeTenant, Tenant... authorized) {
        AppUser user = new AppUser();
        user.setId(UUID.randomUUID());
        user.setUsername("ada");
        user.setStatus(RecordStatus.ACTIVE);
        user.setTenant(homeTenant);
        user.getAuthorizedTenants().addAll(List.of(authorized));
        return user;
    }

    private List<String> accessibleKeys(AppUser user) {
        return access.accessible(user).stream().map(n -> n.tenant().getKey()).toList();
    }

    @Test
    void accessToAMasterInheritsEveryDescendantInTreeOrder() {
        AppUser ada = user(home, acme);
        assertThat(accessibleKeys(ada)).containsExactly("acme", "argentina", "brazil", "saopaulo", "default");
        assertThat(access.accessible(ada)).extracting(TenantHierarchy.Node::depth).containsExactly(0, 1, 1, 2, 0);
        assertThat(access.canAccess(ada, sao.getId())).isTrue();
        assertThat(access.canAccess(ada, other.getId())).isFalse();
    }

    @Test
    void aChildOnlyUserGetsNeitherTheMasterNorTheSiblings() {
        AppUser bob = user(home, brazil);
        assertThat(accessibleKeys(bob)).containsExactly("brazil", "saopaulo", "default");
        assertThat(access.canAccess(bob, acme.getId())).isFalse();
        assertThat(access.canAccess(bob, argentina.getId())).isFalse();
    }

    @Test
    void lockedMastersHideTheirChildrenAndUnlockingRestoresThem() {
        AppUser ada = user(home, acme);
        acme.setStatus(RecordStatus.LOCKED);
        assertThat(accessibleKeys(ada)).containsExactly("default");
        assertThat(access.canAccess(ada, sao.getId())).isFalse();

        AppUser child = user(sao);
        assertThat(accessibleKeys(child)).isEmpty();
        assertThat(access.canAccess(child, sao.getId())).isFalse();

        acme.setStatus(RecordStatus.ACTIVE);
        assertThat(access.canAccess(child, sao.getId())).isTrue();
    }

    @Test
    void rootAndTenantManagersSeeEveryEffectivelyActiveTenant() {
        AppUser manager = user(home);
        manager.getPermissions().add("TENANT_MANAGER");
        other.setStatus(RecordStatus.LOCKED);
        assertThat(accessibleKeys(manager)).containsExactly("acme", "argentina", "brazil", "saopaulo", "default");
        assertThat(access.canAccess(manager, other.getId())).isFalse();
        assertThat(access.canAccess(manager, null)).isFalse();

        AppUser root = user(home);
        PermissionGroup rootGroup = new PermissionGroup();
        rootGroup.setRoot(true);
        rootGroup.setStatus(RecordStatus.ACTIVE);
        root.getGroups().add(rootGroup);
        assertThat(access.canAccess(root, sao.getId())).isTrue();
        assertThat(TenantAccessService.seesAllTenants(new EffectivePermissions(false, new TreeSet<>()))).isFalse();
        assertThat(TenantAccessService.seesAllTenants(new EffectivePermissions(true, new TreeSet<>()))).isTrue();
    }

    @Test
    void directTenantsAreTheHomePlusTheAuthorizedOnes() {
        AppUser homeless = user(null);
        homeless.setAuthorizedTenants(null);
        assertThat(TenantAccessService.directTenantIds(homeless)).isEmpty();
        assertThat(accessibleKeys(homeless)).isEmpty();
        assertThat(TenantAccessService.directTenantIds(user(home, acme))).containsExactlyInAnyOrder(home.getId(), acme.getId());
    }
}
