package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.group;
import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

class UserServiceBehaviourTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final GroupRepository groups = mock(GroupRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final AppUser ada = user("ada", home);
    private UserService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode(any())).thenReturn("encoded");
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findAll()).thenAnswer(inv -> List.of(home));
        when(users.findById(ada.getId())).thenReturn(Optional.of(ada));
        service = new UserService(users, tenants, groups, encoder, new PermissionResolver(), new PrivilegeGuard(),
                refreshTokens, audit, new TenantAccessService(tenants, new PermissionResolver()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void listAndGetStayInsideTheCallerTenantUnlessTheyCanSeeAll() {
        signIn(UUID.randomUUID(), home, false);
        when(users.search(eq(home.getId()), eq("%ada%"), any())).thenReturn(new PageImpl<>(List.of(ada)));
        assertThat(service.list(0, 20, " ada ", false).content()).extracting(row -> row.username()).containsExactly("ada");

        signIn(UUID.randomUUID(), home, false, "USER_VIEW_ALL_DATA");
        when(users.search(isNull(), isNull(), any())).thenReturn(new PageImpl<>(List.of()));
        assertThat(service.list(-1, 0, " ", true).totalElements()).isZero();

        assertThat(service.get(ada.getId()).email()).isEqualTo("ada@example.com");
        Tenant other = tenant("other", RecordStatus.ACTIVE);
        ada.setTenant(other);
        signIn(UUID.randomUUID(), home, false);
        assertNotFound(() -> service.get(ada.getId()));
        ada.setTenant(null);
        assertNotFound(() -> service.get(ada.getId()));
        ada.setTenant(home);
        when(users.findById(ada.getId())).thenReturn(Optional.empty());
        assertNotFound(() -> service.get(ada.getId()));
    }

    @Test
    void createValidatesUniquenessTenantAndGroups() {
        signIn(UUID.randomUUID(), home, true);
        PermissionGroup ops = group("Ops", "USER_LIST");
        when(groups.findByIdIn(any())).thenReturn(List.of(ops));

        var created = service.create(new CreateUserRequest(" Bob ", "Bob Smith", " Bob@X.io ", "  ", "password1", "pt-BR",
                Arrays.asList(ops.getId(), ops.getId(), null), Arrays.asList(" USER_LIST ", "", null), null, null));

        assertThat(created.username()).isEqualTo("bob");
        assertThat(created.email()).isEqualTo("bob@x.io");
        assertThat(created.locale()).isEqualTo("pt-BR");
        assertThat(created.mobile()).isNull();
        assertThat(created.groupIds()).containsExactly(ops.getId());
        verify(audit).record(eq("auth-service"), eq("User"), any(), eq("CREATE"), eq("username=bob"));

        assertForbidden(() -> service.create(request("rootuser", "a@b.c", null)));
        assertBadRequest(() -> service.create(request("  ", "a@b.c", null)));
        assertBadRequest(() -> service.create(request("ada", "  ", null)));
        when(users.existsByUsername("ada")).thenReturn(true);
        assertConflict(() -> service.create(request("ada", "ada2@example.com", null)));
        when(users.existsByUsername(any())).thenReturn(false);
        when(users.existsByEmail("ada@example.com")).thenReturn(true);
        assertConflict(() -> service.create(request("ada", "ada@example.com", null)));
        when(users.existsByEmail(any())).thenReturn(false);
        assertBadRequest(() -> service.create(new CreateUserRequest("ada", "Ada", "ada@example.com", null, "password1",
                "12345678901234567", null, null, null, null)));

        Tenant other = tenant("other", RecordStatus.ACTIVE);
        signIn(UUID.randomUUID(), home, false, "USER_LIST");
        assertForbidden(() -> service.create(request("ada", "new@example.com", other.getId())));
        signIn(UUID.randomUUID(), home, false, "USER_VIEW_ALL_DATA", "USER_LIST");
        when(tenants.findById(other.getId())).thenReturn(Optional.empty());
        assertNotFound(() -> service.create(request("ada", "new@example.com", other.getId())));
        when(tenants.findById(other.getId())).thenReturn(Optional.of(other));
        assertThat(service.create(request("ada", "new@example.com", other.getId())).tenantKey()).isEqualTo("other");

        when(tenants.findById(home.getId())).thenReturn(Optional.empty());
        assertNotFound(() -> service.create(request("ada", "home@example.com", home.getId())));
        when(groups.findByIdIn(any())).thenReturn(List.of());
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        assertBadRequest(() -> service.create(new CreateUserRequest("ada", "Ada", "ada@example.com", null, "password1", "en",
                List.of(UUID.randomUUID()), null, null, null)));
        signIn(UUID.randomUUID(), home, false);
        assertForbidden(() -> service.create(new CreateUserRequest("ada", "Ada", "ada@example.com", null, "password1", "en",
                null, List.of("TENANT_EDIT"), null, null)));
    }

    @Test
    void updatePasswordLockAndDeleteFollowThePrivilegeRules() {
        UUID caller = UUID.randomUUID();
        signIn(caller, home, false, "USER_EDIT");
        when(users.existsByEmailAndIdNot("ada@example.com", ada.getId())).thenReturn(false);

        var updated = service.update(ada.getId(), new UpdateUserRequest(" Ada Lovelace ", " Ada@Example.com ", " 555 ", "en",
                List.of(), List.of(), UUID.randomUUID(), null, null));
        assertThat(updated.name()).isEqualTo("Ada Lovelace");
        assertThat(updated.email()).isEqualTo("ada@example.com");
        assertThat(ada.getMobile()).isEqualTo("555");
        verify(audit).record(eq("auth-service"), eq("User"), eq(ada.getId()), eq("UPDATE"), any());

        assertBadRequest(() -> service.update(ada.getId(), update("  ")));
        when(users.existsByEmailAndIdNot("taken@example.com", ada.getId())).thenReturn(true);
        assertConflict(() -> service.update(ada.getId(), update("taken@example.com")));
        assertBadRequest(() -> service.update(ada.getId(), new UpdateUserRequest("Ada", "ada@example.com", null,
                "12345678901234567", List.of(), List.of(), null, null, null)));

        ada.setSystemUser(true);
        assertForbidden(() -> service.changePassword(ada.getId(), "long-enough"));
        signIn(ada.getId(), home, false);
        service.changePassword(ada.getId(), "long-enough");
        assertThat(ada.getPasswordHash()).isEqualTo("encoded");
        verify(refreshTokens).revokeAllForUser(eq(ada.getId()), any());

        signIn(caller, home, true);
        assertBadRequest(() -> service.changePassword(ada.getId(), "short"));
        ada.setSystemUser(true);
        assertForbidden(() -> service.lock(ada.getId()));
        assertForbidden(() -> service.delete(ada.getId()));
        ada.setSystemUser(false);
        assertThat(service.lock(ada.getId()).status()).isEqualTo("LOCKED");
        assertThat(service.unlock(ada.getId()).status()).isEqualTo("ACTIVE");
        service.delete(ada.getId());
        verify(users).delete(ada);
        verify(audit).record(eq("auth-service"), eq("User"), eq(ada.getId()), eq("DELETE"), any());
        verify(audit).record(eq("auth-service"), eq("User"), eq(ada.getId()), eq("LOCK"), any());
        verify(audit).record(eq("auth-service"), eq("User"), eq(ada.getId()), eq("PASSWORD_CHANGE"), any());
    }

    @Test
    void mayMoveTenantsRequiresBothPermissionsUnlessRoot() {
        var nobody = signIn(UUID.randomUUID(), home, false, "TENANT_LIST");
        assertThat(UserService.mayMoveTenants(nobody)).isFalse();
        var both = signIn(UUID.randomUUID(), home, false, "TENANT_LIST", "TENANT_EDIT");
        assertThat(UserService.mayMoveTenants(both)).isTrue();
        assertThat(UserService.mayMoveTenants(signIn(UUID.randomUUID(), home, true))).isTrue();
        verify(users, never()).delete(any());
    }

    private CreateUserRequest request(String username, String email, UUID tenantId) {
        return new CreateUserRequest(username, "Name", email, null, "password1", "en", null, null, tenantId, null);
    }

    private UpdateUserRequest update(String email) {
        return new UpdateUserRequest("Ada", email, null, "en", List.of(), List.of(), null, null, null);
    }

    private static void assertNotFound(Runnable action) {
        assertStatus(action, HttpStatus.NOT_FOUND);
    }

    private static void assertForbidden(Runnable action) {
        assertStatus(action, HttpStatus.FORBIDDEN);
    }

    private static void assertConflict(Runnable action) {
        assertStatus(action, HttpStatus.CONFLICT);
    }

    private static void assertBadRequest(Runnable action) {
        assertStatus(action, HttpStatus.BAD_REQUEST);
    }

    private static void assertStatus(Runnable action, HttpStatus status) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(status));
    }
}
