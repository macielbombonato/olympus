package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

class MeServiceBehaviourTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserService userService = mock(UserService.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final AppUser ada = user("ada", home);
    private MeService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode(any())).thenReturn("encoded");
        when(encoder.matches("current", "hash")).thenReturn(true);
        ada.setPasswordHash("hash");
        when(users.findById(ada.getId())).thenReturn(Optional.of(ada));
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findAll()).thenAnswer(inv -> List.of(home));
        service = new MeService(users, tenants, userService, encoder, new PermissionResolver(), refreshTokens, audit, new TenantAccessService(tenants, new PermissionResolver()));
        signIn(ada.getId(), home, false);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void currentAndProfileUpdateRejectBadInputAndWriteTheProfile() {
        assertThat(service.current().username()).isEqualTo("ada");
        assertThat(service.current().tenant().key()).isEqualTo("default");

        UUID avatar = UUID.randomUUID();
        var updated = service.update(new UpdateMeRequest(" Ada ", " Ada@Example.com ", " 9 ", "pt-BR", avatar, null));
        assertThat(updated.name()).isEqualTo("Ada");
        assertThat(updated.email()).isEqualTo("ada@example.com");
        assertThat(updated.locale()).isEqualTo("pt-BR");
        assertThat(ada.getAvatarFileId()).isEqualTo(avatar);
        assertThat(ada.getMobile()).isEqualTo("9");
        verify(userService).moveHomeTenant(any(), eq(ada), eq(null));
        verify(audit).record(eq("auth-service"), eq("User"), eq(ada.getId()), eq("UPDATE"), eq("profile"));

        assertStatus(() -> service.update(new UpdateMeRequest("Ada", " ", null, "en", null, null)), HttpStatus.BAD_REQUEST);
        when(users.existsByEmailAndIdNot("taken@example.com", ada.getId())).thenReturn(true);
        assertStatus(() -> service.update(new UpdateMeRequest("Ada", "taken@example.com", null, "en", null, null)), HttpStatus.CONFLICT);
        assertStatus(() -> service.update(new UpdateMeRequest("Ada", "ada@example.com", null, "12345678901234567", null, null)),
                HttpStatus.BAD_REQUEST);
    }

    @Test
    void changePasswordChecksTheCurrentSecretAndRevokesSessions() {
        assertStatus(() -> service.changePassword("nope", "long-enough"), HttpStatus.BAD_REQUEST);
        assertStatus(() -> service.changePassword("current", "short"), HttpStatus.BAD_REQUEST);
        service.changePassword("current", "long-enough");
        assertThat(ada.getPasswordHash()).isEqualTo("encoded");
        assertThat(ada.getUpdatedBy()).isEqualTo("ada");
        verify(refreshTokens).revokeAllForUser(eq(ada.getId()), any());
        verify(audit).record(eq("auth-service"), eq("User"), eq(ada.getId()), eq("PASSWORD_CHANGE"), eq("password changed"));
    }

    @Test
    void missingUserOrSessionTenantIsNotFound() {
        when(users.findById(ada.getId())).thenReturn(Optional.empty());
        assertStatus(service::current, HttpStatus.NOT_FOUND);

        when(users.findById(ada.getId())).thenReturn(Optional.of(ada));
        OlympusPrincipal principal = new OlympusPrincipal(ada.getId(), "ada", "Ada", "ada@example.com", null, null, false,
                Set.of(), List.of(), "en");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
        assertStatus(service::current, HttpStatus.NOT_FOUND);

        signIn(ada.getId(), home, false);
        when(tenants.findById(home.getId())).thenReturn(Optional.empty());
        assertStatus(service::current, HttpStatus.NOT_FOUND);
    }

    private static void assertStatus(Runnable action, HttpStatus status) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(status));
    }
}
