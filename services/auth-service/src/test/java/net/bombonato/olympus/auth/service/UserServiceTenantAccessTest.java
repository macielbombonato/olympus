package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collection;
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

import net.bombonato.olympus.auth.api.CreateUserRequest;
import net.bombonato.olympus.auth.api.TenantRef;
import net.bombonato.olympus.auth.api.UpdateUserRequest;
import net.bombonato.olympus.auth.domain.AppUser;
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

class UserServiceTenantAccessTest {

    private static final String[] MANAGER = {"USER_VIEW_ALL_DATA", "USER_CREATE", "USER_EDIT", "TENANT_LIST",
            "TENANT_EDIT"};

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final Tenant acme = tenant("acme", RecordStatus.ACTIVE);
    private final Tenant beta = tenant("beta", RecordStatus.ACTIVE);
    private final Tenant locked = tenant("locked", RecordStatus.LOCKED);
    private final AppUser alice = user("alice", home);
    private UserService service;

    @BeforeEach
    void setUp() {
        List<Tenant> all = List.of(home, acme, beta, locked);
        when(tenants.findAll()).thenReturn(all);
        for (Tenant t : all) {
            when(tenants.findById(t.getId())).thenReturn(Optional.of(t));
        }
        when(tenants.findAllById(anyCollection())).thenAnswer(inv -> {
            Collection<UUID> ids = inv.getArgument(0);
            return all.stream().filter(t -> ids.contains(t.getId())).toList();
        });
        alice.getAuthorizedTenants().add(home);
        when(users.findById(alice.getId())).thenReturn(Optional.of(alice));
        when(users.existsByEmailAndIdNot(anyString(), any())).thenReturn(false);
        service = new UserService(users, tenants, mock(GroupRepository.class), mock(PasswordEncoder.class),
                new PermissionResolver(), new PrivilegeGuard(), refreshTokens, audit,
                new TenantAccessService(tenants, new PermissionResolver()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void caller(boolean root, String... permissions) {
        OlympusPrincipal principal = new OlympusPrincipal(UUID.randomUUID(), "caller", "Caller", "c@example.com",
                "default", home.getId(), root, Set.of(permissions), List.of(), "en");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    private UpdateUserRequest update(UUID homeId, List<UUID> tenantIds) {
        return new UpdateUserRequest(alice.getName(), alice.getEmail(), null, "en", List.of(), List.of(), null, homeId,
                tenantIds);
    }

    private static CreateUserRequest create(List<UUID> tenantIds) {
        return new CreateUserRequest("bob", "Bob", "bob@example.com", null, "password1", "en", List.of(), List.of(),
                null, tenantIds);
    }

    private static void assertStatus(Runnable action, HttpStatus status, String message) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(status))
                .hasMessageContaining(message);
    }

    @Test
    void createStoresTheHomeAndTheRequestedTenants() {
        caller(false, MANAGER);
        var created = service.create(create(List.of(acme.getId(), beta.getId())));
        assertThat(created.tenantIds()).containsExactlyInAnyOrder(home.getId(), acme.getId(), beta.getId());
        assertThat(created.tenants()).extracting(TenantRef::key).containsExactly("acme", "beta", "default");
        verify(audit).record(eq("auth-service"), eq("User"), any(), eq("CREATE"), contains("tenants=[acme, beta, default]"));

        var plain = service.create(create(null));
        assertThat(plain.tenantIds()).containsExactly(home.getId());
    }

    @Test
    void changingTheTenantsNeedsTenantListAndEdit() {
        caller(false, "USER_VIEW_ALL_DATA", "USER_CREATE", "USER_EDIT", "TENANT_LIST");
        assertStatus(() -> service.create(create(List.of(acme.getId()))), HttpStatus.FORBIDDEN, "TENANT_EDIT");
        assertStatus(() -> service.update(alice.getId(), update(null, List.of(acme.getId()))), HttpStatus.FORBIDDEN,
                "TENANT_EDIT");

        // Repeating the current set (or only the home) is not a change and needs nothing extra.
        service.update(alice.getId(), update(null, List.of(home.getId())));
        service.update(alice.getId(), update(null, List.of()));
        assertThat(alice.getAuthorizedTenants()).containsExactly(home);

        caller(true);
        service.update(alice.getId(), update(null, List.of(acme.getId())));
        assertThat(alice.getAuthorizedTenants()).containsExactlyInAnyOrder(home, acme);
        verify(audit).record(eq("auth-service"), eq("User"), eq(alice.getId()), eq("TENANT_ACCESS"), contains("added=[acme]"));
        verify(refreshTokens, never()).revokeAllForUser(any(), any());
    }

    @Test
    void newTenantsMustExistAndBeEffectivelyActive() {
        caller(false, MANAGER);
        assertStatus(() -> service.update(alice.getId(), update(null, List.of(UUID.randomUUID()))),
                HttpStatus.BAD_REQUEST, "Unknown tenant");
        assertStatus(() -> service.update(alice.getId(), update(null, List.of(locked.getId()))),
                HttpStatus.BAD_REQUEST, "Tenant is not active: locked");
        assertThat(alice.getAuthorizedTenants()).containsExactly(home);

        // A tenant granted before it was locked may be kept.
        alice.getAuthorizedTenants().add(locked);
        service.update(alice.getId(), update(null, List.of(locked.getId(), acme.getId())));
        assertThat(alice.getAuthorizedTenants()).containsExactlyInAnyOrder(home, locked, acme);
    }

    @Test
    void removingATenantRevokesTheSessionsOfTheUser() {
        alice.getAuthorizedTenants().addAll(List.of(acme, beta));
        caller(false, MANAGER);
        var response = service.update(alice.getId(), update(null, List.of(acme.getId())));
        assertThat(response.tenantIds()).containsExactlyInAnyOrder(home.getId(), acme.getId());
        assertThat(alice.getAuthorizedTenants()).containsExactlyInAnyOrder(home, acme);
        verify(refreshTokens).revokeAllForUser(eq(alice.getId()), any());
        verify(audit).record(eq("auth-service"), eq("User"), eq(alice.getId()), eq("TENANT_ACCESS"), contains("removed=[beta]"));

        // Omitting tenantIds keeps the current set.
        service.update(alice.getId(), update(null, null));
        assertThat(alice.getAuthorizedTenants()).containsExactlyInAnyOrder(home, acme);
    }

    @Test
    void movingTheHomeReplacesItInTheAuthorizedSet() {
        alice.getAuthorizedTenants().add(beta);
        caller(false, MANAGER);
        service.update(alice.getId(), update(acme.getId(), null));
        assertThat(alice.getTenant()).isSameAs(acme);
        assertThat(alice.getAuthorizedTenants()).containsExactlyInAnyOrder(acme, beta);

        // Keeping the old home explicitly is allowed.
        service.update(alice.getId(), update(home.getId(), List.of(acme.getId(), beta.getId())));
        assertThat(alice.getTenant()).isSameAs(home);
        assertThat(alice.getAuthorizedTenants()).containsExactlyInAnyOrder(home, acme, beta);
    }
}
