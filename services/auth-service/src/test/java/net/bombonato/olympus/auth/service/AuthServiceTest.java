package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.PasswordResetTokenRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.ActiveKey;
import net.bombonato.olympus.auth.security.IssuedRefresh;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.web.ApiException;

class AuthServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final PasswordResetTokenRepository resets = mock(PasswordResetTokenRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final JwtService jwt = mock(JwtService.class);
    private final SigningKeyProvider keys = mock(SigningKeyProvider.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final MailService mail = mock(MailService.class);
    private final AuthProperties props = new AuthProperties();
    private final Tenant tenant = new Tenant();
    private final AppUser user = new AppUser();
    private final List<Tenant> known = new ArrayList<>();
    private AuthService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenReturn("dummy-hash");
        when(encoder.matches(anyString(), anyString())).thenReturn(false);
        when(encoder.matches("secret", "hash")).thenReturn(true);
        when(keys.current()).thenReturn(new ActiveKey("kid", null, null));
        when(jwt.issue(any(), nullable(java.security.interfaces.RSAPrivateKey.class), any())).thenReturn("access");
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(users.findByUsername(anyString())).thenReturn(Optional.empty());
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());

        tenant.setId(UUID.randomUUID());
        tenant.setKey("default");
        tenant.setName("Default");
        tenant.setStatus(RecordStatus.ACTIVE);
        tenant.setSendAuthEmail(true);

        user.setId(UUID.randomUUID());
        user.setUsername("alice");
        user.setEmail("alice@example.com");
        user.setName("Alice");
        user.setPasswordHash("hash");
        user.setStatus(RecordStatus.ACTIVE);
        user.setLocale("en");
        user.setTenant(tenant);

        when(refreshTokens.issue(any(), any(), nullable(UUID.class), any(), any(), nullable(String.class), nullable(String.class)))
                .thenReturn(new IssuedRefresh(UUID.randomUUID(), "refresh-raw", UUID.randomUUID(), user.getId(), tenant.getId(),
                        Instant.now().plusSeconds(60)));

        known.add(tenant);
        when(tenants.findAll()).thenAnswer(invocation -> List.copyOf(known));
        when(tenants.findByKey(anyString())).thenAnswer(invocation -> known.stream()
                .filter(t -> t.getKey().equals(invocation.getArgument(0))).findFirst());
        PermissionResolver resolver = new PermissionResolver();
        service = new AuthService(users, tenants, resets, encoder, resolver, jwt, keys, refreshTokens,
                props, new OlympusProperties(), audit, mail, new TenantAccessService(tenants, resolver));
    }

    @Test
    void loginByUsernameOrEmailUpdatesSignInAndAudits() {
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(user));

        var first = service.login("Alice", "secret", null, "10.0.0.8", "junit");
        var second = service.login("alice@example.com", "secret", "DEFAULT", "10.0.0.9", "junit");

        assertThat(first.accessToken()).isEqualTo("access");
        assertThat(first.refreshToken()).isEqualTo("refresh-raw");
        assertThat(first.tokenType()).isEqualTo("Bearer");
        assertThat(first.expiresIn()).isEqualTo(900);
        assertThat(first.user().username()).isEqualTo("alice");
        assertThat(first.user().root()).isFalse();
        assertThat(user.getSignInCount()).isEqualTo(2);
        assertThat(user.getLastSignInIp()).isEqualTo("10.0.0.8");
        assertThat(user.getCurrentSignInIp()).isEqualTo("10.0.0.9");
        assertThat(second.user().tenant().key()).isEqualTo("default");

        ArgumentCaptor<JwtService.AccessClaims> claims = ArgumentCaptor.forClass(JwtService.AccessClaims.class);
        verify(jwt, org.mockito.Mockito.atLeastOnce()).issue(claims.capture(), nullable(java.security.interfaces.RSAPrivateKey.class), eq("kid"));
        assertThat(claims.getValue().tenantKey()).isEqualTo("default");
        assertThat(claims.getValue().username()).isEqualTo("alice");
        verify(audit, org.mockito.Mockito.atLeastOnce()).record(eq("auth-service"), eq("User"), eq(user.getId()), eq("LOGIN"),
                org.mockito.ArgumentMatchers.contains("10.0.0.9"));
        verify(mail, org.mockito.Mockito.atLeastOnce()).sendSignIn(tenant, user, "10.0.0.9");
    }

    @Test
    void loginWithATenantKeyEntersAnyAccessibleTenant() {
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        Tenant acme = new Tenant();
        acme.setId(UUID.randomUUID());
        acme.setKey("acme");
        acme.setName("Acme");
        acme.setStatus(RecordStatus.ACTIVE);
        Tenant branch = new Tenant();
        branch.setId(UUID.randomUUID());
        branch.setKey("acme-br");
        branch.setName("Acme BR");
        branch.setStatus(RecordStatus.ACTIVE);
        branch.setParentTenantId(acme.getId());
        known.addAll(List.of(acme, branch));

        assertThat(message("alice", "secret", "acme-br")).isEqualTo("Invalid credentials");
        user.getAuthorizedTenants().add(acme);
        assertThat(service.login("alice", "secret", " ACME-BR ", "127.0.0.1", "junit").user().tenant().key())
                .isEqualTo("acme-br");
        acme.setStatus(RecordStatus.LOCKED);
        assertThat(message("alice", "secret", "acme-br")).isEqualTo("Invalid credentials");
        assertThat(service.login("alice", "secret", null, "127.0.0.1", "junit").user().tenant().key()).isEqualTo("default");
    }

    @Test
    void failuresShareOneGenericMessage() {
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        String unknown = message("nobody", "secret", null);
        String wrongPassword = message("alice", "nope", null);
        user.setStatus(RecordStatus.LOCKED);
        String lockedUser = message("alice", "secret", null);
        user.setStatus(RecordStatus.ACTIVE);
        tenant.setStatus(RecordStatus.LOCKED);
        String lockedTenant = message("alice", "secret", null);
        tenant.setStatus(RecordStatus.ACTIVE);
        String otherTenant = message("alice", "secret", "other");

        assertThat(unknown).isEqualTo("Invalid credentials");
        assertThat(wrongPassword).isEqualTo(unknown);
        assertThat(lockedUser).isEqualTo(unknown);
        assertThat(lockedTenant).isEqualTo(unknown);
        assertThat(otherTenant).isEqualTo(unknown);
        assertThat(user.getSignInCount()).isZero();
        verify(audit, never()).record(any(), any(), any(), eq("LOGIN"), any());
        verify(mail, never()).sendSignIn(any(), any(), any());
    }

    @Test
    void reissueHomeSessionIssuesTokensForTheCurrentHomeTenant() {
        Tenant acme = new Tenant();
        acme.setId(UUID.randomUUID());
        acme.setKey("acme");
        acme.setName("Acme");
        acme.setStatus(RecordStatus.ACTIVE);
        known.add(acme);
        user.setTenant(acme);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        var principal = new net.bombonato.olympus.common.security.OlympusPrincipal(user.getId(), "alice", "Alice",
                "alice@example.com", "default", tenant.getId(), false, java.util.Set.of(), java.util.List.of(), "en");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.TestingAuthenticationToken(principal, null));
        try {
            var response = service.reissueHomeSession("10.0.0.1", "junit");

            assertThat(response.user().tenant().key()).isEqualTo("acme");
            verify(refreshTokens).issue(eq(user.getId()), eq(acme.getId()), nullable(UUID.class), any(), any(),
                    nullable(String.class), nullable(String.class));
            verify(audit).record(eq("auth-service"), eq("User"), eq(user.getId()), eq("SESSION_REISSUE"), anyString());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void reissueHomeSessionWorksForRootuserAfterMovingToAnotherTenant() {
        Tenant acme = new Tenant();
        acme.setId(UUID.randomUUID());
        acme.setKey("acme");
        acme.setName("Acme");
        acme.setStatus(RecordStatus.ACTIVE);
        known.add(acme);
        user.setUsername("rootuser");
        user.setSystemUser(true);
        user.setTenant(acme);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        // The access token still names the previous tenant; reissue must follow the account's new home.
        var principal = new net.bombonato.olympus.common.security.OlympusPrincipal(user.getId(), "rootuser", "Root",
                "root@olympus.local", "default", tenant.getId(), true, java.util.Set.of(), java.util.List.of("Root Group"), "en");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.TestingAuthenticationToken(principal, null));
        try {
            var response = service.reissueHomeSession("10.0.0.1", "junit");

            assertThat(response.user().root()).isTrue();
            assertThat(response.user().username()).isEqualTo("rootuser");
            assertThat(response.user().tenant().key()).isEqualTo("acme");
            verify(refreshTokens).issue(eq(user.getId()), eq(acme.getId()), nullable(UUID.class), any(), any(),
                    nullable(String.class), nullable(String.class));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private String message(String username, String password, String tenantKey) {
        try {
            service.login(username, password, tenantKey, "127.0.0.1", "junit");
        } catch (ApiException ex) {
            assertThat(ex.status()).isEqualTo(HttpStatus.UNAUTHORIZED);
            return ex.getMessage();
        }
        throw new AssertionError("login should have failed");
    }
}
