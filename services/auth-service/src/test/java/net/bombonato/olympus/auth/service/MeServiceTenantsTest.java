package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import net.bombonato.olympus.auth.api.AccessibleTenant;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.web.ApiException;

class MeServiceTenantsTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final Tenant acme = tenant("acme", RecordStatus.ACTIVE);
    private final Tenant branch = tenant("acme-br", RecordStatus.ACTIVE);
    private final Tenant other = tenant("other", RecordStatus.ACTIVE);
    private final AppUser ada = user("ada", home);
    private MeService service;

    @BeforeEach
    void setUp() {
        branch.setParentTenantId(acme.getId());
        ada.getAuthorizedTenants().add(acme);
        when(users.findById(ada.getId())).thenReturn(Optional.of(ada));
        for (Tenant t : List.of(home, acme, branch, other)) {
            when(tenants.findById(t.getId())).thenReturn(Optional.of(t));
        }
        when(tenants.findAll()).thenAnswer(inv -> List.of(other, branch, home, acme));
        PermissionResolver resolver = new PermissionResolver();
        service = new MeService(users, tenants, mock(UserService.class), mock(PasswordEncoder.class), resolver,
                mock(RefreshTokenService.class), mock(AuditPublisher.class), new TenantAccessService(tenants, resolver));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void listsTheAccessibleTenantsInTreeOrderMarkingHomeAndCurrent() {
        signIn(ada.getId(), branch, false);
        List<AccessibleTenant> listed = service.tenants();
        assertThat(listed).extracting(AccessibleTenant::key).containsExactly("acme", "acme-br", "default");
        assertThat(listed).extracting(AccessibleTenant::depth).containsExactly(0, 1, 0);
        assertThat(listed).extracting(AccessibleTenant::home).containsExactly(false, false, true);
        assertThat(listed).extracting(AccessibleTenant::current).containsExactly(false, true, false);
        assertThat(listed.get(1).parentTenantId()).isEqualTo(acme.getId());
    }

    @Test
    void currentAnswers401OnceTheSessionTenantIsNoLongerAccessible() {
        signIn(ada.getId(), branch, false);
        assertThat(service.current().tenant().key()).isEqualTo("acme-br");

        acme.setStatus(RecordStatus.LOCKED);
        assertUnauthorized();
        acme.setStatus(RecordStatus.ACTIVE);

        ada.getAuthorizedTenants().clear();
        assertUnauthorized();
        assertThat(service.tenants()).extracting(AccessibleTenant::key).containsExactly("default");
    }

    private void assertUnauthorized() {
        assertThatThrownBy(service::current)
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.UNAUTHORIZED))
                .hasMessageContaining("revoked");
    }
}
