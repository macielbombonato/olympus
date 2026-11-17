package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;

class PermissionResolverTest {

    private final PermissionResolver resolver = new PermissionResolver();

    @Test
    void emptyUserHasNothing() {
        EffectivePermissions result = resolver.resolve(false, Set.of(), List.of());

        assertThat(result.root()).isFalse();
        assertThat(result.permissions()).isEmpty();
    }

    @Test
    void nullCollectionsAreEmpty() {
        EffectivePermissions result = resolver.resolve(false, null, null);

        assertThat(result.root()).isFalse();
        assertThat(result.permissions()).isEmpty();
    }

    @Test
    void unionsDirectAndActiveGroupsAndSorts() {
        EffectivePermissions result = resolver.resolve(false,
                Set.of("USER_EDIT", "USER_LIST"),
                List.of(
                        new GroupAccess("ACTIVE", false, Set.of("USER_VIEW", "USER_LIST")),
                        new GroupAccess("ACTIVE", false, Set.of("GROUP_LIST"))));

        assertThat(result.root()).isFalse();
        assertThat(result.permissions()).containsExactly("GROUP_LIST", "USER_EDIT", "USER_LIST", "USER_VIEW");
    }

    @Test
    void lockedGroupContributesNeitherPermissionsNorRoot() {
        EffectivePermissions result = resolver.resolve(false,
                Set.of("USER_LIST"),
                List.of(new GroupAccess("LOCKED", true, Set.of("USER_REMOVE", "TENANT_MANAGER"))));

        assertThat(result.root()).isFalse();
        assertThat(result.permissions()).containsExactly("USER_LIST");
    }

    @Test
    void activeRootGroupGrantsRootAndItsPermissions() {
        EffectivePermissions result = resolver.resolve(false, Set.of(),
                List.of(new GroupAccess("ACTIVE", true, Set.of("USER_VIEW"))));

        assertThat(result.root()).isTrue();
        assertThat(result.permissions()).containsExactly("USER_VIEW");
    }

    @Test
    void systemUserIsRootEvenWithoutGroups() {
        EffectivePermissions result = resolver.resolve(true, Set.of("AUDIT_LIST"), List.of());

        assertThat(result.root()).isTrue();
        assertThat(result.permissions()).containsExactly("AUDIT_LIST");
    }

    @Test
    void systemUserIgnoresLockedGroupButKeepsDirectPermissions() {
        EffectivePermissions result = resolver.resolve(true,
                Set.of("USER_LIST"),
                List.of(new GroupAccess("LOCKED", false, Set.of("USER_REMOVE"))));

        assertThat(result.root()).isTrue();
        assertThat(result.permissions()).containsExactly("USER_LIST");
    }

    @Test
    void resolvesTheSameWayFromAUserEntity() {
        AppUser user = new AppUser();
        user.setSystemUser(false);
        user.getPermissions().add("USER_LIST");
        PermissionGroup locked = new PermissionGroup();
        locked.setStatus(RecordStatus.LOCKED);
        locked.setRoot(true);
        locked.getPermissions().add("USER_REMOVE");
        user.getGroups().add(locked);

        EffectivePermissions result = resolver.resolve(user);

        assertThat(result.root()).isFalse();
        assertThat(result.permissions()).containsExactly("USER_LIST");
    }
}
