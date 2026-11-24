package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.PasswordResetToken;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.RefreshToken;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.PasswordResetTokenRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.ActiveKey;
import net.bombonato.olympus.auth.security.IssuedRefresh;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.RefreshTokenReuseException;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;

class AuthServiceCoverageTest {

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
        when(encoder.encode(anyString())).thenAnswer(invocation -> "enc:" + invocation.getArgument(0));
        when(encoder.matches(anyString(), anyString())).thenReturn(false);
        when(encoder.matches("secret", "hash")).thenReturn(true);
        when(keys.current()).thenReturn(new ActiveKey("kid", null, null));
        when(jwt.issue(any(), nullable(java.security.interfaces.RSAPrivateKey.class), any())).thenReturn("access");
        when(users.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(users.findByUsername(anyString())).thenReturn(Optional.empty());
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());
        props.setPublicUrl("http://localhost:3000///");

        tenant.setId(UUID.randomUUID());
        tenant.setKey("default");
        tenant.setName("Default");
        tenant.setStatus(RecordStatus.ACTIVE);

        user.setId(UUID.randomUUID());
        user.setUsername("alice");
        user.setEmail("alice@example.com");
        user.setName("Alice");
        user.setPasswordHash("hash");
        user.setStatus(RecordStatus.ACTIVE);
        user.setTenant(tenant);

        when(refreshTokens.issue(any(), any(), nullable(UUID.class), any(), any(), nullable(String.class), nullable(String.class)))
                .thenReturn(issued());
        known.add(tenant);
        when(tenants.findAll()).thenAnswer(invocation -> List.copyOf(known));
        PermissionResolver resolver = new PermissionResolver();
        service = new AuthService(users, tenants, resets, encoder, resolver, jwt, keys, refreshTokens,
                props, new OlympusProperties(), audit, mail, new TenantAccessService(tenants, resolver));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void loginRejectsBlankHashBrokenHashAndNullPasswordWithoutADistinctMessage() {
        when(users.findByUsername("alice")).thenReturn(Optional.of(user));
        user.setPasswordHash("  ");
        assertUnauthorized(() -> service.login("alice", "secret", "   ", null, null));
        verify(encoder, never()).matches(eq("secret"), eq("  "));

        user.setPasswordHash("weird");
        when(encoder.matches("secret", "weird")).thenThrow(new IllegalArgumentException("not bcrypt"));
        assertUnauthorized(() -> service.login("alice", "secret", null, "10.0.0.1", "ua"));

        user.setPasswordHash("hash");
        assertUnauthorized(() -> service.login("alice", null, null, "10.0.0.1", "ua"));
        verify(encoder).matches("", "enc:olympus-dummy-password");

        assertUnauthorized(() -> service.login(null, "secret", null, null, null));
        verify(encoder).matches("secret", "enc:olympus-dummy-password");
        verify(audit, never()).record(any(), any(), any(), eq("LOGIN"), any());
    }

    @Test
    void refreshIssuesTheNextTokenOrRevokesWhenTheAccountCannotContinue() {
        RefreshToken current = presented();
        when(refreshTokens.requireUsable(eq("raw"), any())).thenReturn(current);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(tenants.findById(tenant.getId())).thenReturn(Optional.of(tenant));
        when(refreshTokens.rotate(eq(current), any(), any(), eq("ua"), eq("10.0.0.2"))).thenReturn(issued());

        assertThat(service.refresh("raw", "10.0.0.2", "ua").accessToken()).isEqualTo("access");

        user.setStatus(RecordStatus.LOCKED);
        assertUnauthorized(() -> service.refresh("raw", "10.0.0.2", "ua"));
        verify(refreshTokens).revokeAllForUser(eq(user.getId()), any());

        user.setStatus(RecordStatus.ACTIVE);
        tenant.setStatus(RecordStatus.LOCKED);
        assertUnauthorized(() -> service.refresh("raw", "10.0.0.2", "ua"));
        verify(refreshTokens).revokeFamily(eq(current.getFamilyId()), any());

        when(users.findById(user.getId())).thenReturn(Optional.empty());
        assertUnauthorized(() -> service.refresh("raw", "10.0.0.2", "ua"));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(tenants.findById(tenant.getId())).thenReturn(Optional.empty());
        assertUnauthorized(() -> service.refresh("raw", "10.0.0.2", "ua"));

        when(refreshTokens.requireUsable(eq("reused"), any())).thenThrow(new RefreshTokenReuseException());
        assertThatThrownBy(() -> service.refresh("reused", "10.0.0.2", "ua"))
                .isInstanceOf(RefreshTokenReuseException.class);
    }

    @Test
    void logoutAuditsWhenTheSessionIsKnownAndIgnoresAnUnknownToken() {
        RefreshToken current = presented();
        when(refreshTokens.lookup("raw")).thenReturn(Optional.of(current));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(tenants.findById(tenant.getId())).thenReturn(Optional.of(tenant));

        service.logout("raw");
        verify(audit).record(eq("auth-service"), eq("User"), eq(user.getId()), eq("LOGOUT"), eq("session revoked"));
        verify(refreshTokens).revokePresentedFamily(eq("raw"), any());

        when(users.findById(user.getId())).thenReturn(Optional.empty());
        service.logout("raw");
        when(tenants.findById(tenant.getId())).thenReturn(Optional.empty());
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        user.setTenant(null);
        service.logout("raw");
        when(refreshTokens.lookup("missing")).thenReturn(Optional.empty());
        service.logout("missing");
        verify(refreshTokens).revokePresentedFamily(eq("missing"), any());
    }

    @Test
    void forgotPasswordRotatesTokensAndResetConsumesAValidOne() {
        PasswordResetToken previous = new PasswordResetToken();
        previous.setId(UUID.randomUUID());
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(user));
        when(resets.findByUserIdAndUsedAtIsNull(user.getId())).thenReturn(List.of(previous));

        service.forgotPassword(null);
        service.forgotPassword("  ");
        service.forgotPassword("ada@example.com");
        verify(resets, never()).save(any());

        service.forgotPassword(" Alice@Example.com ");
        assertThat(previous.getUsedAt()).isNotNull();
        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        verify(mail).send(eq(tenant), eq("alice@example.com"), eq("Reset your Olympus password"), contains("expires in 1 hour"),
                link.capture());
        assertThat(link.getValue()).startsWith("http://localhost:3000/reset-password?token=");
        assertThat(link.getValue()).doesNotContain("3000//");
        verify(audit).record(eq("auth-service"), eq("User"), eq(user.getId()), eq("PASSWORD_FORGOT"), any());

        user.setStatus(RecordStatus.LOCKED);
        service.forgotPassword("alice@example.com");
        user.setStatus(RecordStatus.ACTIVE);
        user.setTenant(null);
        props.setPublicUrl(null);
        service.forgotPassword("alice@example.com");
        verify(mail).send(isNull(), eq("alice@example.com"), any(), any(), contains("/reset-password?token="));

        assertThatThrownBy(() -> service.resetPassword("raw", "short"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("8 characters");
        when(resets.findByTokenHash(anyString())).thenReturn(Optional.empty());
        assertBadRequest(() -> service.resetPassword("missing", "long-enough"));

        PasswordResetToken token = new PasswordResetToken();
        token.setUserId(user.getId());
        token.setExpiresAt(Instant.now().plusSeconds(60));
        when(resets.findByTokenHash(anyString())).thenReturn(Optional.of(token));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        service.resetPassword("raw", "long-enough");
        assertThat(user.getPasswordHash()).isEqualTo("enc:long-enough");
        assertThat(token.getUsedAt()).isNotNull();
        verify(refreshTokens).revokeAllForUser(eq(user.getId()), any());
        verify(audit).record(eq("auth-service"), eq("User"), eq(user.getId()), eq("PASSWORD_RESET"), any());

        token.setUsedAt(Instant.now());
        assertBadRequest(() -> service.resetPassword("raw", "long-enough"));
        token.setUsedAt(null);
        token.setExpiresAt(Instant.now().minusSeconds(5));
        assertBadRequest(() -> service.resetPassword("raw", "long-enough"));
        token.setExpiresAt(null);
        assertBadRequest(() -> service.resetPassword("raw", "long-enough"));
        token.setExpiresAt(Instant.now().plusSeconds(60));
        when(users.findById(user.getId())).thenReturn(Optional.empty());
        assertBadRequest(() -> service.resetPassword("raw", "long-enough"));
    }

    @Test
    void switchTenantRequiresAnActiveCallerAndAnAccessibleTarget() {
        signIn(true);
        UUID targetId = UUID.randomUUID();
        when(users.findById(user.getId())).thenReturn(Optional.empty());
        assertUnauthorized(() -> service.switchTenant(targetId, "10.0.0.3", "ua"));
        user.setStatus(RecordStatus.LOCKED);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        assertUnauthorized(() -> service.switchTenant(targetId, "10.0.0.3", "ua"));
        user.setStatus(RecordStatus.ACTIVE);

        // The token claims TENANT_MANAGER but the stored account does not have it: plain user rules apply.
        assertThatThrownBy(() -> service.switchTenant(targetId, "10.0.0.3", "ua"))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));

        user.getPermissions().add("TENANT_MANAGER");
        assertThatThrownBy(() -> service.switchTenant(targetId, "10.0.0.3", "ua"))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND));

        Tenant target = new Tenant();
        target.setId(targetId);
        target.setKey("acme");
        target.setName("Acme");
        target.setStatus(RecordStatus.LOCKED);
        known.add(target);
        assertThatThrownBy(() -> service.switchTenant(targetId, "10.0.0.3", "ua"))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST));

        target.setStatus(RecordStatus.ACTIVE);
        assertThat(service.switchTenant(targetId, "10.0.0.3", "ua").refreshToken()).isEqualTo("refresh-raw");
        verify(audit).record(eq("auth-service"), eq("User"), eq(user.getId()), eq("SWITCH_TENANT"), contains("acme"));
    }

    @Test
    void reissueRejectsAnInactiveHome() {
        signIn(false);
        user.setStatus(RecordStatus.LOCKED);
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        assertUnauthorized(() -> service.reissueHomeSession("10.0.0.1", "ua"));
        user.setStatus(RecordStatus.ACTIVE);
        user.setTenant(null);
        assertUnauthorized(() -> service.reissueHomeSession("10.0.0.1", "ua"));
        user.setTenant(tenant);
        tenant.setStatus(RecordStatus.LOCKED);
        assertUnauthorized(() -> service.reissueHomeSession("10.0.0.1", "ua"));
        when(users.findById(user.getId())).thenReturn(Optional.empty());
        assertUnauthorized(() -> service.reissueHomeSession("10.0.0.1", "ua"));
    }

    private void signIn(boolean tenantManager) {
        Set<String> permissions = tenantManager ? Set.of("TENANT_MANAGER") : Set.of();
        OlympusPrincipal principal = new OlympusPrincipal(user.getId(), user.getUsername(), user.getName(), user.getEmail(),
                tenant.getKey(), tenant.getId(), false, permissions, List.of(), "en");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    private RefreshToken presented() {
        RefreshToken token = new RefreshToken();
        token.setUserId(user.getId());
        token.setTenantId(tenant.getId());
        token.setFamilyId(UUID.randomUUID());
        return token;
    }

    private IssuedRefresh issued() {
        return new IssuedRefresh(UUID.randomUUID(), "refresh-raw", UUID.randomUUID(), user.getId(), tenant.getId(),
                Instant.now().plusSeconds(60));
    }

    private static void assertUnauthorized(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    private static void assertBadRequest(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
