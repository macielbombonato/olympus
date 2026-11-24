package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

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
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

class UserServiceTenantMoveTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final GroupRepository groups = mock(GroupRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final Tenant acme = tenant("acme", RecordStatus.ACTIVE);
    private final AppUser alice = user("alice", home);
    private UserService service;

    @BeforeEach
    void setUp() {
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findAll()).thenAnswer(inv -> List.of(home, acme));
        when(tenants.findById(acme.getId())).thenReturn(Optional.of(acme));
        when(users.findById(alice.getId())).thenReturn(Optional.of(alice));
        when(users.existsByEmailAndIdNot(anyString(), any())).thenReturn(false);
        service = new UserService(users, tenants, groups, mock(PasswordEncoder.class), new PermissionResolver(),
                new PrivilegeGuard(), refreshTokens, audit, new TenantAccessService(tenants, new PermissionResolver()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static Tenant tenant(String key, RecordStatus status) {
        Tenant t = new Tenant();
        t.setId(UUID.randomUUID());
        t.setKey(key);
        t.setName(key);
        t.setStatus(status);
        return t;
    }

    private static AppUser user(String username, Tenant tenant) {
        AppUser u = new AppUser();
        u.setId(UUID.randomUUID());
        u.setUsername(username);
        u.setEmail(username + "@example.com");
        u.setName(username);
        u.setTenant(tenant);
        u.setStatus(RecordStatus.ACTIVE);
        return u;
    }

    private void caller(UUID userId, boolean root, String... permissions) {
        OlympusPrincipal principal = new OlympusPrincipal(userId, "caller", "Caller", "c@example.com", "default",
                home.getId(), root, Set.of(permissions), List.of(), "en");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    private UpdateUserRequest request(AppUser target, UUID tenantId) {
        return new UpdateUserRequest(target.getName(), target.getEmail(), null, "en", List.of(), List.of(), null, tenantId, null);
    }

    @Test
    void callerWithTenantListAndEditMovesTheUserAndRevokesItsSessions() {
        PermissionGroup group = new PermissionGroup();
        group.setId(UUID.randomUUID());
        group.setName("Support");
        group.getPermissions().add("USER_LIST");
        alice.getGroups().add(group);
        alice.getPermissions().add("USER_LIST");
        when(groups.findByIdIn(List.of(group.getId()))).thenReturn(List.of(group));
        caller(UUID.randomUUID(), false, "USER_VIEW_ALL_DATA", "USER_EDIT", "USER_LIST", "TENANT_LIST", "TENANT_EDIT");

        var response = service.update(alice.getId(), new UpdateUserRequest(alice.getName(), alice.getEmail(), null, "en",
                List.of(group.getId()), List.of("USER_LIST"), null, acme.getId(), null));

        assertThat(alice.getTenant()).isSameAs(acme);
        assertThat(response.tenantKey()).isEqualTo("acme");
        assertThat(response.tenantId()).isEqualTo(acme.getId());
        // Groups and direct permissions are platform-wide, not tenant-scoped: they are kept.
        assertThat(alice.getGroups()).containsExactly(group);
        assertThat(alice.getPermissions()).containsExactly("USER_LIST");
        verify(refreshTokens).revokeAllForUser(eq(alice.getId()), any());
        verify(audit).record(eq("auth-service"), eq("User"), eq(alice.getId()), eq("MOVE_TENANT"), contains("from=default, to=acme"));
    }

    @Test
    void rootMovesWithoutHoldingTheTenantPermissions() {
        caller(UUID.randomUUID(), true);

        service.update(alice.getId(), request(alice, acme.getId()));

        assertThat(alice.getTenant()).isSameAs(acme);
        verify(refreshTokens).revokeAllForUser(eq(alice.getId()), any());
    }

    @Test
    void callerWithoutTenantPermissionsGets403AndTheUserStaysPut() {
        caller(UUID.randomUUID(), false, "USER_VIEW_ALL_DATA", "USER_EDIT");

        assertForbidden(request(alice, acme.getId()));
        caller(UUID.randomUUID(), false, "USER_VIEW_ALL_DATA", "USER_EDIT", "TENANT_LIST");
        assertForbidden(request(alice, acme.getId()));
        caller(UUID.randomUUID(), false, "USER_VIEW_ALL_DATA", "USER_EDIT", "TENANT_EDIT");
        assertForbidden(request(alice, acme.getId()));

        assertThat(alice.getTenant()).isSameAs(home);
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
        verify(audit, never()).record(any(), any(), any(), eq("MOVE_TENANT"), any());
    }

    @Test
    void callerWithoutTenantPermissionsCanStillEditWhenTheTenantIsOmittedOrUnchanged() {
        caller(UUID.randomUUID(), false, "USER_VIEW_ALL_DATA", "USER_EDIT");

        service.update(alice.getId(), request(alice, null));
        service.update(alice.getId(), request(alice, home.getId()));

        assertThat(alice.getTenant()).isSameAs(home);
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void rootuserCanBeMovedByRootAndKeepsTheRootGroup() {
        AppUser rootuser = rootuserWithRootGroup();
        caller(UUID.randomUUID(), true);

        var response = service.update(rootuser.getId(), moveRequest(rootuser, acme.getId()));

        assertThat(response.tenantKey()).isEqualTo("acme");
        assertThat(rootuser.getTenant()).isSameAs(acme);
        assertThat(rootuser.isSystemUser()).isTrue();
        assertThat(rootuser.getGroups()).extracting(PermissionGroup::getName).containsExactly("Root Group");
        assertThat(rootuser.getPermissions()).containsExactly("USER_LIST");
        verify(refreshTokens).revokeAllForUser(eq(rootuser.getId()), any());
    }

    @Test
    void rootuserCanMoveThemselves() {
        AppUser rootuser = rootuserWithRootGroup();
        caller(rootuser.getId(), true);

        service.update(rootuser.getId(), moveRequest(rootuser, acme.getId()));

        assertThat(rootuser.getTenant()).isSameAs(acme);
        assertThat(rootuser.getGroups()).extracting(PermissionGroup::getName).containsExactly("Root Group");
        verify(refreshTokens).revokeAllForUser(eq(rootuser.getId()), any());
    }

    @Test
    void movingRootuserRejectsAGroupOrPermissionChangeAndStaysPut() {
        AppUser rootuser = rootuserWithRootGroup();
        caller(UUID.randomUUID(), true);

        assertThatThrownBy(() -> service.update(rootuser.getId(), request(rootuser, acme.getId())))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(e.getMessage()).contains("groups and permissions");
                });

        assertThat(rootuser.getTenant()).isSameAs(home);
        assertThat(rootuser.getGroups()).extracting(PermissionGroup::getName).containsExactly("Root Group");
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void nonRootCallerStillCannotEditRootuser() {
        AppUser rootuser = rootuserWithRootGroup();
        caller(UUID.randomUUID(), false, "USER_VIEW_ALL_DATA", "USER_EDIT", "TENANT_LIST", "TENANT_EDIT");

        assertThatThrownBy(() -> service.update(rootuser.getId(), moveRequest(rootuser, acme.getId())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(rootuser.getTenant()).isSameAs(home);
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void rejectsUnknownAndLockedDestinations() {
        Tenant frozen = tenant("frozen", RecordStatus.LOCKED);
        when(tenants.findById(frozen.getId())).thenReturn(Optional.of(frozen));
        caller(UUID.randomUUID(), true);

        assertThatThrownBy(() -> service.update(alice.getId(), request(alice, frozen.getId())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.update(alice.getId(), request(alice, UUID.randomUUID())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));

        assertThat(alice.getTenant()).isSameAs(home);
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void selfMoveWorksForACallerWithTheTenantPermissionsAndRevokesItsOwnSessions() {
        caller(alice.getId(), false, "USER_VIEW_ALL_DATA", "USER_EDIT", "TENANT_LIST", "TENANT_EDIT");

        var response = service.update(alice.getId(), request(alice, acme.getId()));

        assertThat(response.tenantKey()).isEqualTo("acme");
        verify(refreshTokens).revokeAllForUser(eq(alice.getId()), any());
    }

    @Test
    void selfMoveWithoutTenantPermissionsIsForbidden() {
        caller(alice.getId(), false, "USER_VIEW_ALL_DATA", "USER_EDIT");

        assertForbidden(request(alice, acme.getId()));
        assertThat(alice.getTenant()).isSameAs(home);
    }

    private AppUser rootuserWithRootGroup() {
        AppUser rootuser = user("rootuser", home);
        rootuser.setSystemUser(true);
        PermissionGroup rootGroup = new PermissionGroup();
        rootGroup.setId(UUID.randomUUID());
        rootGroup.setName("Root Group");
        rootGroup.setRoot(true);
        rootGroup.setSystemGroup(true);
        rootuser.getGroups().add(rootGroup);
        rootuser.getPermissions().add("USER_LIST");
        when(users.findById(rootuser.getId())).thenReturn(Optional.of(rootuser));
        when(groups.findByIdIn(List.of(rootGroup.getId()))).thenReturn(List.of(rootGroup));
        return rootuser;
    }

    private UpdateUserRequest moveRequest(AppUser target, UUID tenantId) {
        List<UUID> groupIds = target.getGroups().stream().map(PermissionGroup::getId).toList();
        return new UpdateUserRequest(target.getName(), target.getEmail(), null, "en", groupIds,
                List.copyOf(target.getPermissions()), null, tenantId, null);
    }

    private void assertForbidden(UpdateUserRequest request) {
        assertThatThrownBy(() -> service.update(alice.getId(), request))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
