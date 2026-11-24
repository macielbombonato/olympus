package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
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
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import net.bombonato.olympus.auth.api.UpdateMeRequest;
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

class MeServiceProfileTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final AppUser ada = user("ada", home);
    private MeService service;

    @BeforeEach
    void setUp() {
        ada.setPasswordHash("hash");
        when(users.findById(ada.getId())).thenReturn(Optional.of(ada));
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findAll()).thenAnswer(inv -> List.of(home));
        when(encoder.encode(anyString())).thenAnswer(inv -> "enc:" + inv.getArgument(0));
        UserService userService = new UserService(users, tenants, mock(GroupRepository.class), encoder,
                new PermissionResolver(), new PrivilegeGuard(), refreshTokens, audit, new TenantAccessService(tenants, new PermissionResolver()));
        service = new MeService(users, tenants, userService, encoder, new PermissionResolver(), refreshTokens, audit, new TenantAccessService(tenants, new PermissionResolver()));
        signIn(ada.getId(), home, false);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void currentAndUpdate() {
        assertThat(service.current().username()).isEqualTo("ada");

        var me = service.update(new UpdateMeRequest(" Ada L ", " ADA@x.io ", " 1 ", " pt-BR ", null, null));

        assertThat(me.name()).isEqualTo("Ada L");
        assertThat(ada.getEmail()).isEqualTo("ada@x.io");
        assertThat(ada.getMobile()).isEqualTo("1");
        assertThat(ada.getLocale()).isEqualTo("pt-BR");
        verify(audit).record(any(), eq("User"), eq(ada.getId()), eq("UPDATE"), eq("profile"));
    }

    @Test
    void updateValidation() {
        assertThatThrownBy(() -> service.update(new UpdateMeRequest("A", " ", null, null, null, null)))
                .hasMessageContaining("Email is required");
        when(users.existsByEmailAndIdNot("dup@x.io", ada.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.update(new UpdateMeRequest("A", "dup@x.io", null, null, null, null)))
                .hasMessageContaining("Email already exists");
        assertThatThrownBy(() -> service.update(new UpdateMeRequest("A", "a@x.io", null, "x".repeat(17), null, null)))
                .hasMessageContaining("Locale");
    }

    @Test
    void changePasswordChecksTheCurrentOne() {
        when(encoder.matches("old-password", "hash")).thenReturn(true);

        assertThatThrownBy(() -> service.changePassword("wrong", "new-password")).hasMessageContaining("incorrect");
        assertThatThrownBy(() -> service.changePassword("old-password", "short")).hasMessageContaining("8 characters");
        verify(refreshTokens, never()).revokeAllForUser(any(), any());

        service.changePassword("old-password", "new-password");
        assertThat(ada.getPasswordHash()).isEqualTo("enc:new-password");
        verify(refreshTokens).revokeAllForUser(eq(ada.getId()), any());
        verify(audit).record(any(), eq("User"), eq(ada.getId()), eq("PASSWORD_CHANGE"), any());
    }

    @Test
    void missingUserOrSessionTenantIsNotFound() {
        signIn(UUID.randomUUID(), home, false);
        assertThatThrownBy(() -> service.current()).hasMessageContaining("not found");

        OlympusPrincipal noTenant = new OlympusPrincipal(ada.getId(), "ada", "Ada", "a@x.io", null, null, false,
                Set.of(), List.of(), "en");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(noTenant, null));
        assertThatThrownBy(() -> service.current()).hasMessageContaining("Tenant");

        signIn(ada.getId(), tenant("gone", RecordStatus.ACTIVE), false);
        assertThatThrownBy(() -> service.current()).hasMessageContaining("Tenant");
    }
}
