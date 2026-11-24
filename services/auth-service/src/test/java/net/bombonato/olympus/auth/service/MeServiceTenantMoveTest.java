package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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

import net.bombonato.olympus.auth.api.UpdateMeRequest;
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

class MeServiceTenantMoveTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final GroupRepository groups = mock(GroupRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default");
    private final Tenant acme = tenant("acme");
    private final AppUser rootuser = rootuser();
    private MeService service;

    @BeforeEach
    void setUp() {
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findAll()).thenAnswer(inv -> List.of(home, acme));
        when(tenants.findById(acme.getId())).thenReturn(Optional.of(acme));
        when(users.findById(rootuser.getId())).thenReturn(Optional.of(rootuser));
        when(users.existsByEmailAndIdNot(anyString(), any())).thenReturn(false);
        UserService usersService = new UserService(users, tenants, groups, mock(PasswordEncoder.class), new PermissionResolver(),
                new PrivilegeGuard(), refreshTokens, audit, new TenantAccessService(tenants, new PermissionResolver()));
        service = new MeService(users, tenants, usersService, mock(PasswordEncoder.class), new PermissionResolver(), refreshTokens,
                audit, new TenantAccessService(tenants, new PermissionResolver()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rootuserMovesFromTheProfileAndKeepsTheRootGroup() {
        caller(rootuser.getId(), true);

        var me = service.update(new UpdateMeRequest("Root User", rootuser.getEmail(), null, "en", null, acme.getId()));

        assertThat(rootuser.getTenant()).isSameAs(acme);
        assertThat(rootuser.isSystemUser()).isTrue();
        assertThat(rootuser.getGroups()).extracting(PermissionGroup::getName).containsExactly("Root Group");
        assertThat(rootuser.getName()).isEqualTo("Root User");
        // The access token still names the previous tenant until the client reissues the session.
        assertThat(me.tenant().key()).isEqualTo("default");
        verify(refreshTokens).revokeAllForUser(eq(rootuser.getId()), any());
    }

    @Test
    void profileUpdateWithoutATenantChangeDoesNotRevokeSessions() {
        caller(rootuser.getId(), true);

        service.update(new UpdateMeRequest(rootuser.getName(), rootuser.getEmail(), null, "en", null, home.getId()));
        service.update(new UpdateMeRequest(rootuser.getName(), rootuser.getEmail(), null, "en", null, null));

        assertThat(rootuser.getTenant()).isSameAs(home);
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void callerWithoutTenantPermissionsCannotMoveFromTheProfile() {
        AppUser alice = user("alice", home);
        when(users.findById(alice.getId())).thenReturn(Optional.of(alice));
        caller(alice.getId(), false, "USER_EDIT");

        assertThatThrownBy(() -> service.update(new UpdateMeRequest("Ada", alice.getEmail(), null, "en", null, acme.getId())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(alice.getTenant()).isSameAs(home);
        assertThat(alice.getName()).isEqualTo("alice");
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void callerWithTenantListAndEditCanMoveThemselvesFromTheProfile() {
        AppUser alice = user("alice", home);
        when(users.findById(alice.getId())).thenReturn(Optional.of(alice));
        caller(alice.getId(), false, "TENANT_LIST", "TENANT_EDIT");

        service.update(new UpdateMeRequest(alice.getName(), alice.getEmail(), null, "en", null, acme.getId()));

        assertThat(alice.getTenant()).isSameAs(acme);
        verify(refreshTokens).revokeAllForUser(eq(alice.getId()), any());
    }

    private void caller(UUID userId, boolean root, String... permissions) {
        OlympusPrincipal principal = new OlympusPrincipal(userId, "caller", "Caller", "c@example.com", "default",
                home.getId(), root, Set.of(permissions), List.of(), "en");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    private static Tenant tenant(String key) {
        Tenant t = new Tenant();
        t.setId(UUID.randomUUID());
        t.setKey(key);
        t.setName(key);
        t.setStatus(RecordStatus.ACTIVE);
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

    private AppUser rootuser() {
        AppUser rootuser = user("rootuser", home);
        rootuser.setSystemUser(true);
        PermissionGroup rootGroup = new PermissionGroup();
        rootGroup.setId(UUID.randomUUID());
        rootGroup.setName("Root Group");
        rootGroup.setRoot(true);
        rootGroup.setSystemGroup(true);
        rootuser.getGroups().add(rootGroup);
        return rootuser;
    }
}
