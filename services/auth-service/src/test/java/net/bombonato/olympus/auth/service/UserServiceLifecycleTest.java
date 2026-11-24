package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.group;
import static net.bombonato.olympus.auth.AuthTestData.principal;
import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import net.bombonato.olympus.auth.api.CreateUserRequest;
import net.bombonato.olympus.auth.api.UpdateUserRequest;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PermissionGroup;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.GroupRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.PrivilegeGuard;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.web.ApiException;

class UserServiceLifecycleTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final GroupRepository groups = mock(GroupRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final Tenant acme = tenant("acme", RecordStatus.ACTIVE);
    private final AppUser bob = user("bob", home);
    private final AppUser root = user("rootuser", home);
    private UserService service;

    @BeforeEach
    void setUp() {
        root.setSystemUser(true);
        when(encoder.encode(anyString())).thenAnswer(inv -> "enc:" + inv.getArgument(0));
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findAll()).thenAnswer(inv -> List.of(home, acme));
        when(tenants.findById(acme.getId())).thenReturn(Optional.of(acme));
        when(users.findById(bob.getId())).thenReturn(Optional.of(bob));
        when(users.findById(root.getId())).thenReturn(Optional.of(root));
        service = new UserService(users, tenants, groups, encoder, new PermissionResolver(), new PrivilegeGuard(),
                refreshTokens, audit, new TenantAccessService(tenants, new PermissionResolver()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static CreateUserRequest create(String username, String email, List<UUID> groupIds, List<String> perms,
            UUID tenantId) {
        return new CreateUserRequest(username, " Carol ", email, " ", "password1", null, groupIds, perms, tenantId, null);
    }

    private static HttpStatus status(Throwable t) {
        return ((ApiException) t).status();
    }

    @Test
    void listScopesToTheCallerTenantUnlessViewAllIsHeld() {
        when(users.search(any(), any(), any())).thenReturn(new PageImpl<>(List.of(bob)));

        signIn(UUID.randomUUID(), home, false, "USER_LIST");
        service.list(0, 10, "b", true);
        verify(users).search(eq(home.getId()), eq("%b%"), any());

        signIn(UUID.randomUUID(), home, false, "USER_VIEW_ALL_DATA");
        assertThat(service.list(0, 10, null, true).content()).hasSize(1);
        verify(users).search(isNull(), isNull(), any());

        service.list(0, 10, null, false);
        verify(users).search(eq(home.getId()), isNull(), any());
    }

    @Test
    void getHidesUsersOfOtherTenants() {
        AppUser foreign = user("zed", acme);
        AppUser homeless = user("nomad", null);
        when(users.findById(foreign.getId())).thenReturn(Optional.of(foreign));
        when(users.findById(homeless.getId())).thenReturn(Optional.of(homeless));
        signIn(UUID.randomUUID(), home, false);

        assertThat(service.get(bob.getId()).username()).isEqualTo("bob");
        assertThatThrownBy(() -> service.get(foreign.getId())).hasMessageContaining("not found");
        assertThatThrownBy(() -> service.get(homeless.getId())).hasMessageContaining("not found");
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).hasMessageContaining("not found");

        signIn(UUID.randomUUID(), home, false, "USER_VIEW_ALL_DATA");
        assertThat(service.get(foreign.getId()).username()).isEqualTo("zed");
    }

    @Test
    void createBuildsTheUserInTheCallerTenant() {
        PermissionGroup support = group("Support", "USER_LIST");
        when(groups.findByIdIn(List.of(support.getId()))).thenReturn(List.of(support));
        signIn(UUID.randomUUID(), home, false, "USER_LIST");

        var r = service.create(create(" Carol ", " Carol@Example.com ", Arrays.asList(support.getId(), null, support.getId()),
                List.of("USER_LIST"), null));

        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(saved.capture());
        AppUser u = saved.getValue();
        assertThat(u.getUsername()).isEqualTo("carol");
        assertThat(u.getEmail()).isEqualTo("carol@example.com");
        assertThat(u.getName()).isEqualTo("Carol");
        assertThat(u.getMobile()).isNull();
        assertThat(u.getLocale()).isEqualTo("en");
        assertThat(u.getPasswordHash()).isEqualTo("enc:password1");
        assertThat(u.getTenant()).isSameAs(home);
        assertThat(u.getGroups()).containsExactly(support);
        assertThat(r.username()).isEqualTo("carol");
        verify(audit).record(eq("auth-service"), eq("User"), any(), eq("CREATE"), eq("username=carol"));
    }

    @Test
    void createInAnotherTenantNeedsViewAll() {
        signIn(UUID.randomUUID(), home, false);
        assertThatThrownBy(() -> service.create(create("carol", "c@x.io", null, null, acme.getId())))
                .satisfies(t -> assertThat(status(t)).isEqualTo(HttpStatus.FORBIDDEN));

        signIn(UUID.randomUUID(), home, false, "USER_VIEW_ALL_DATA");
        service.create(create("carol", "c@x.io", null, null, acme.getId()));
        ArgumentCaptor<AppUser> saved = ArgumentCaptor.forClass(AppUser.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().getTenant()).isSameAs(acme);

        assertThatThrownBy(() -> service.create(create("dave", "d@x.io", null, null, UUID.randomUUID())))
                .hasMessageContaining("not found");
    }

    @Test
    void createValidation() {
        signIn(UUID.randomUUID(), home, false);
        PermissionGroup rootGroup = group("Root Group");
        rootGroup.setRoot(true);
        when(groups.findByIdIn(List.of(rootGroup.getId()))).thenReturn(List.of(rootGroup));
        UUID ghost = UUID.randomUUID();
        when(groups.findByIdIn(List.of(ghost))).thenReturn(List.of());
        when(users.existsByUsername("taken")).thenReturn(true);
        when(users.existsByEmail("taken@x.io")).thenReturn(true);

        assertThatThrownBy(() -> service.create(create(" ", "c@x.io", null, null, null))).hasMessageContaining("required");
        assertThatThrownBy(() -> service.create(create("carol", " ", null, null, null))).hasMessageContaining("required");
        assertThatThrownBy(() -> service.create(create("RootUser", "c@x.io", null, null, null))).hasMessageContaining("reserved");
        assertThatThrownBy(() -> service.create(new CreateUserRequest("carol", "C", "c@x.io", null, "short", null, null,
                null, null, null))).hasMessageContaining("8 characters");
        assertThatThrownBy(() -> service.create(create("taken", "c@x.io", null, null, null))).hasMessageContaining("Username");
        assertThatThrownBy(() -> service.create(create("carol", "taken@x.io", null, null, null))).hasMessageContaining("Email");
        assertThatThrownBy(() -> service.create(create("carol", "c@x.io", List.of(ghost), null, null)))
                .hasMessageContaining("Unknown group");
        assertThatThrownBy(() -> service.create(create("carol", "c@x.io", List.of(rootGroup.getId()), null, null)))
                .hasMessageContaining("root group");
        assertThatThrownBy(() -> service.create(create("carol", "c@x.io", null, List.of("TENANT_EDIT"), null)))
                .hasMessageContaining("TENANT_EDIT");
        assertThatThrownBy(() -> service.create(new CreateUserRequest("carol", "C", "c@x.io", null, "password1",
                "x".repeat(17), null, null, null, null))).hasMessageContaining("Locale");
        verify(users, never()).save(any());
    }

    private UpdateUserRequest update(AppUser target, List<UUID> groupIds, List<String> perms) {
        return new UpdateUserRequest(" New Name ", target.getEmail(), " 555 ", "pt-BR", groupIds, perms, null, null, null);
    }

    @Test
    void updateGrantsOnlyNewGroupsAndPermissions() {
        PermissionGroup held = group("Held", "TENANT_EDIT");
        PermissionGroup fresh = group("Fresh", "USER_LIST");
        bob.getGroups().add(held);
        bob.getPermissions().add("TENANT_EDIT");
        when(groups.findByIdIn(List.of(held.getId(), fresh.getId()))).thenReturn(List.of(held, fresh));
        signIn(UUID.randomUUID(), home, false, "USER_LIST", "USER_EDIT");

        var r = service.update(bob.getId(), update(bob, List.of(held.getId(), fresh.getId()), List.of("TENANT_EDIT")));

        assertThat(r.name()).isEqualTo("New Name");
        assertThat(bob.getMobile()).isEqualTo("555");
        assertThat(bob.getLocale()).isEqualTo("pt-BR");
        assertThat(bob.getGroups()).containsExactlyInAnyOrder(held, fresh);
        verify(audit).record(any(), eq("User"), eq(bob.getId()), eq("UPDATE"), eq("username=bob"));
        verify(refreshTokens, never()).revokeAllForUser(any(), any());

        PermissionGroup secret = group("Secret", "AUDIT_LIST");
        when(groups.findByIdIn(List.of(secret.getId()))).thenReturn(List.of(secret));
        assertThatThrownBy(() -> service.update(bob.getId(), update(bob, List.of(secret.getId()), List.of())))
                .hasMessageContaining("AUDIT_LIST");
    }

    @Test
    void updateValidatesEmail() {
        signIn(UUID.randomUUID(), home, true);
        assertThatThrownBy(() -> service.update(bob.getId(), new UpdateUserRequest("B", " ", null, null, List.of(),
                List.of(), null, null, null))).hasMessageContaining("Email is required");
        when(users.existsByEmailAndIdNot("dup@x.io", bob.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.update(bob.getId(), new UpdateUserRequest("B", "dup@x.io", null, null,
                List.of(), List.of(), null, null, null))).hasMessageContaining("Email already exists");
    }

    @Test
    void rootuserIsProtected() {
        PermissionGroup rootGroup = group("Root Group");
        rootGroup.setRoot(true);
        root.getGroups().add(rootGroup);
        when(groups.findByIdIn(List.of(rootGroup.getId()))).thenReturn(List.of(rootGroup));
        signIn(UUID.randomUUID(), home, false, "USER_EDIT");

        assertThatThrownBy(() -> service.update(root.getId(), update(root, List.of(rootGroup.getId()), List.of())))
                .hasMessageContaining("edited by root");
        assertThatThrownBy(() -> service.changePassword(root.getId(), "new-password"))
                .hasMessageContaining("only be changed by root");
        assertThatThrownBy(() -> service.lock(root.getId())).hasMessageContaining("cannot be locked");
        assertThatThrownBy(() -> service.delete(root.getId())).hasMessageContaining("cannot be deleted");

        signIn(UUID.randomUUID(), home, true);
        assertThatThrownBy(() -> service.update(root.getId(), update(root, List.of(), List.of())))
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> service.update(root.getId(), update(root, List.of(rootGroup.getId()), List.of("X"))))
                .hasMessageContaining("cannot be changed");
        assertThat(service.update(root.getId(), update(root, List.of(rootGroup.getId()), List.of())).name())
                .isEqualTo("New Name");

        signIn(root.getId(), home, true);
        service.changePassword(root.getId(), "new-password");
        assertThat(root.getPasswordHash()).isEqualTo("enc:new-password");
    }

    @Test
    void passwordLockUnlockDelete() {
        signIn(UUID.randomUUID(), home, false, "USER_EDIT");

        service.changePassword(bob.getId(), "new-password");
        assertThat(bob.getPasswordHash()).isEqualTo("enc:new-password");
        assertThatThrownBy(() -> service.changePassword(bob.getId(), "short")).hasMessageContaining("8 characters");

        assertThat(service.lock(bob.getId()).status()).isEqualTo("LOCKED");
        assertThat(service.unlock(bob.getId()).status()).isEqualTo("ACTIVE");
        service.delete(bob.getId());

        verify(users).delete(bob);
        verify(refreshTokens, org.mockito.Mockito.times(3)).revokeAllForUser(eq(bob.getId()), any());
        for (String action : List.of("PASSWORD_CHANGE", "LOCK", "UNLOCK", "DELETE")) {
            verify(audit).record(any(), eq("User"), eq(bob.getId()), eq(action), any());
        }
    }

    @Test
    void moveFromATenantlessUserIsAuditedWithPlaceholder() {
        AppUser nomad = user("nomad", null);

        service.moveHomeTenant(principal(UUID.randomUUID(), home, false, "TENANT_LIST", "TENANT_EDIT"), nomad,
                acme.getId());

        assertThat(nomad.getTenant()).isSameAs(acme);
        verify(audit).record(any(), eq("User"), eq(nomad.getId()), eq("MOVE_TENANT"),
                org.mockito.ArgumentMatchers.contains("from=?"));
    }
}
