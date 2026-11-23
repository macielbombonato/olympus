package net.bombonato.olympus.auth.seed;

import static net.bombonato.olympus.auth.AuthTestData.group;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.GroupRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.common.security.CorePermission;

class RootSeederTest {

    private final TenantRepository tenants = mock(TenantRepository.class);
    private final GroupRepository groups = mock(GroupRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AuthProperties props = new AuthProperties();
    private RootSeeder seeder;

    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenAnswer(inv -> "hash:" + inv.getArgument(0));
        when(groups.save(any())).thenAnswer(inv -> {
            PermissionGroup g = inv.getArgument(0);
            if (g.getId() == null) {
                g.setId(java.util.UUID.randomUUID());
            }
            return g;
        });
        when(groups.findByName(anyString())).thenReturn(Optional.empty());
        when(tenants.findByKey(anyString())).thenReturn(Optional.empty());
        when(users.findByUsername(anyString())).thenReturn(Optional.empty());
        props.setRootPassword("change-me-please");
        seeder = new RootSeeder(tenants, groups, users, encoder, props);
    }

    @Test
    void firstBootCreatesTenantGroupsAndRootUser() {
        props.setDefaultTenant(" ");
        props.setRootEmail(null);

        seeder.run(new DefaultApplicationArguments());

        ArgumentCaptor<Tenant> tenant = ArgumentCaptor.forClass(Tenant.class);
        verify(tenants).save(tenant.capture());
        assertThat(tenant.getValue().getKey()).isEqualTo("default");
        ArgumentCaptor<PermissionGroup> saved = ArgumentCaptor.forClass(PermissionGroup.class);
        verify(groups, org.mockito.Mockito.times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(PermissionGroup::getName)
                .containsExactly(RootSeeder.ROOT_GROUP, RootSeeder.ADMINISTRATORS, RootSeeder.USERS);
        assertThat(saved.getAllValues().get(0).isRoot()).isTrue();
        assertThat(saved.getAllValues().get(1).getPermissions())
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(CorePermission.values())
                        .filter(p -> !p.platformLevel()).map(Enum::name).toList())
                .doesNotContain(CorePermission.BACKUP_EXPORT.name(), CorePermission.BACKUP_IMPORT.name());
        ArgumentCaptor<AppUser> root = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(root.capture());
        assertThat(root.getValue().getUsername()).isEqualTo(RootSeeder.ROOT_USER);
        assertThat(root.getValue().getEmail()).isEqualTo("root@olympus.local");
        assertThat(root.getValue().getPasswordHash()).isEqualTo("hash:change-me-please");
        assertThat(root.getValue().isSystemUser()).isTrue();
        assertThat(root.getValue().getGroups()).containsExactly(saved.getAllValues().get(0));
    }

    @Test
    void weakRootPasswordStopsTheSeed() {
        props.setRootPassword("short");
        assertThatThrownBy(() -> seeder.run(new DefaultApplicationArguments())).hasMessageContaining("8 characters");
        verify(users, never()).save(any());
    }

    @Test
    void rerunRepairsFlagsAndMembershipWithoutTouchingThePassword() {
        Tenant existingTenant = tenant("acme", RecordStatus.ACTIVE);
        props.setDefaultTenant(" ACME ");
        props.setRootEmail(" Root@Acme.io ");
        PermissionGroup rootGroup = group(RootSeeder.ROOT_GROUP);
        PermissionGroup admins = group(RootSeeder.ADMINISTRATORS, "USER_LIST");
        AppUser rootUser = user(RootSeeder.ROOT_USER, existingTenant);
        rootUser.setPasswordHash("keep");
        when(tenants.findByKey("acme")).thenReturn(Optional.of(existingTenant));
        when(groups.findByName(RootSeeder.ROOT_GROUP)).thenReturn(Optional.of(rootGroup));
        when(groups.findByName(RootSeeder.ADMINISTRATORS)).thenReturn(Optional.of(admins));
        when(groups.findByName(RootSeeder.USERS)).thenReturn(Optional.of(group(RootSeeder.USERS)));
        when(users.findByUsername(RootSeeder.ROOT_USER)).thenReturn(Optional.of(rootUser));

        seeder.run(new DefaultApplicationArguments());

        verify(tenants, never()).save(any());
        assertThat(rootGroup.isRoot()).isTrue();
        assertThat(rootGroup.isSystemGroup()).isTrue();
        assertThat(admins.getPermissions())
                .hasSize((int) Arrays.stream(CorePermission.values()).filter(p -> !p.platformLevel()).count());
        assertThat(rootUser.isSystemUser()).isTrue();
        assertThat(rootUser.getGroups()).contains(rootGroup);
        assertThat(rootUser.getPasswordHash()).isEqualTo("keep");
        verify(users).save(rootUser);
    }

    @Test
    void steadyStateWritesNothing() {
        Tenant existingTenant = tenant("default", RecordStatus.ACTIVE);
        PermissionGroup rootGroup = group(RootSeeder.ROOT_GROUP);
        rootGroup.setRoot(true);
        rootGroup.setSystemGroup(true);
        PermissionGroup admins = group(RootSeeder.ADMINISTRATORS,
                Arrays.stream(CorePermission.values()).filter(p -> !p.platformLevel()).map(Enum::name)
                        .toArray(String[]::new));
        AppUser rootUser = user(RootSeeder.ROOT_USER, existingTenant);
        rootUser.setSystemUser(true);
        rootUser.getGroups().add(rootGroup);
        when(tenants.findByKey("default")).thenReturn(Optional.of(existingTenant));
        when(groups.findByName(RootSeeder.ROOT_GROUP)).thenReturn(Optional.of(rootGroup));
        when(groups.findByName(RootSeeder.ADMINISTRATORS)).thenReturn(Optional.of(admins));
        when(groups.findByName(RootSeeder.USERS)).thenReturn(Optional.of(group(RootSeeder.USERS)));
        when(users.findByUsername(RootSeeder.ROOT_USER)).thenReturn(Optional.of(rootUser));

        seeder.run(new DefaultApplicationArguments());

        verify(groups, never()).save(any());
        verify(users, never()).save(any());
    }

    @Test
    void customEmailIsLowercased() {
        props.setRootEmail(" Root@Acme.IO ");
        seeder.run(new DefaultApplicationArguments());
        ArgumentCaptor<AppUser> root = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(root.capture());
        assertThat(root.getValue().getEmail()).isEqualTo("root@acme.io");
    }
}
