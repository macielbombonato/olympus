package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.signIn;
import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.security.interfaces.RSAPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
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
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.security.TokenHasher;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.web.ApiException;

class AuthServiceFlowsTest {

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
    private final Tenant home = tenant("default", RecordStatus.ACTIVE);
    private final Tenant acme = tenant("acme", RecordStatus.ACTIVE);
    private final AppUser alice = user("alice", home);
    private final IssuedRefresh issued = new IssuedRefresh(UUID.randomUUID(), "next-raw", UUID.randomUUID(),
            alice.getId(), home.getId(), Instant.now().plusSeconds(60));
    private AuthService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenAnswer(inv -> "enc:" + inv.getArgument(0));
        when(keys.current()).thenReturn(new ActiveKey("kid", null, null));
        when(jwt.issue(any(), nullable(RSAPrivateKey.class), any())).thenReturn("access");
        when(users.findById(alice.getId())).thenReturn(Optional.of(alice));
        when(tenants.findById(home.getId())).thenReturn(Optional.of(home));
        when(tenants.findById(acme.getId())).thenReturn(Optional.of(acme));
        when(refreshTokens.issue(any(), any(), nullable(UUID.class), any(), any(), nullable(String.class),
                nullable(String.class))).thenReturn(issued);
        when(refreshTokens.rotate(any(RefreshToken.class), any(), any(), nullable(String.class), nullable(String.class)))
                .thenReturn(issued);
        props.setPublicUrl("https://olympus.example//");
        when(tenants.findAll()).thenAnswer(inv -> List.of(home, acme));
        PermissionResolver resolver = new PermissionResolver();
        service = new AuthService(users, tenants, resets, encoder, resolver, jwt, keys, refreshTokens,
                props, new OlympusProperties(), audit, mail, new TenantAccessService(tenants, resolver));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private RefreshToken presented(UUID tenantId) {
        RefreshToken t = new RefreshToken();
        t.setId(UUID.randomUUID());
        t.setUserId(alice.getId());
        t.setTenantId(tenantId);
        t.setFamilyId(UUID.randomUUID());
        return t;
    }

    @Test
    void refreshRotatesForActiveUserAndTenant() {
        when(refreshTokens.requireUsable(eq("raw"), any())).thenReturn(presented(home.getId()));

        var r = service.refresh("raw", "1.1.1.1", "ua");

        assertThat(r.refreshToken()).isEqualTo("next-raw");
        assertThat(r.accessToken()).isEqualTo("access");
    }

    @Test
    void refreshRevokesEverythingForALockedUser() {
        when(refreshTokens.requireUsable(eq("raw"), any())).thenReturn(presented(home.getId()));
        alice.setStatus(RecordStatus.LOCKED);

        assertThatThrownBy(() -> service.refresh("raw", null, null)).hasMessageContaining("Invalid refresh token");
        verify(refreshTokens).revokeAllForUser(eq(alice.getId()), any());
    }

    @Test
    void refreshRevokesTheFamilyForALockedTenant() {
        RefreshToken token = presented(acme.getId());
        when(refreshTokens.requireUsable(eq("raw"), any())).thenReturn(token);
        alice.getAuthorizedTenants().add(acme);
        assertThat(service.refresh("raw", null, null).refreshToken()).isEqualTo("next-raw");
        acme.setStatus(RecordStatus.LOCKED);

        assertThatThrownBy(() -> service.refresh("raw", null, null)).hasMessageContaining("Invalid refresh token");
        verify(refreshTokens).revokeFamily(eq(token.getFamilyId()), any());
    }

    @Test
    void refreshStopsOnceTheTenantAuthorizationIsRevoked() {
        RefreshToken token = presented(acme.getId());
        when(refreshTokens.requireUsable(eq("raw"), any())).thenReturn(token);
        alice.getAuthorizedTenants().add(acme);
        service.refresh("raw", null, null);
        alice.getAuthorizedTenants().remove(acme);

        assertThatThrownBy(() -> service.refresh("raw", null, null)).hasMessageContaining("Invalid refresh token");
        verify(refreshTokens).revokeFamily(eq(token.getFamilyId()), any());
    }

    @Test
    void switchTenantFollowsTheHierarchyAndEffectiveBlocking() {
        Tenant child = tenant("acme-br", RecordStatus.ACTIVE);
        child.setParentTenantId(acme.getId());
        when(tenants.findAll()).thenAnswer(inv -> List.of(home, acme, child));
        alice.getAuthorizedTenants().add(acme);
        signIn(alice.getId(), home, false);

        assertThat(service.switchTenant(child.getId(), "ip", "ua").user().tenant().key()).isEqualTo("acme-br");
        assertThat(service.switchTenant(acme.getId(), "ip", "ua").user().tenant().key()).isEqualTo("acme");

        alice.getAuthorizedTenants().clear();
        alice.getAuthorizedTenants().add(child);
        assertThatThrownBy(() -> service.switchTenant(acme.getId(), null, null))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));

        acme.setStatus(RecordStatus.LOCKED);
        assertThatThrownBy(() -> service.switchTenant(child.getId(), null, null))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void refreshForMissingUserOrTenantIsInvalid() {
        RefreshToken orphan = presented(UUID.randomUUID());
        when(refreshTokens.requireUsable(eq("raw"), any())).thenReturn(orphan);
        assertThatThrownBy(() -> service.refresh("raw", null, null)).hasMessageContaining("Invalid refresh token");
        orphan.setUserId(UUID.randomUUID());
        assertThatThrownBy(() -> service.refresh("raw", null, null)).hasMessageContaining("Invalid refresh token");
    }

    @Test
    void logoutAuditsKnownSessionsAndAlwaysRevokes() {
        when(refreshTokens.lookup("raw")).thenReturn(Optional.of(presented(home.getId())));
        service.logout("raw");
        verify(audit).record(eq("auth-service"), eq("User"), eq(alice.getId()), eq("LOGOUT"), any());
        verify(refreshTokens).revokePresentedFamily(eq("raw"), any());

        when(refreshTokens.lookup("unknown")).thenReturn(Optional.empty());
        service.logout("unknown");
        verify(refreshTokens).revokePresentedFamily(eq("unknown"), any());
    }

    @Test
    void forgotPasswordInvalidatesOldTokensAndMailsALink() {
        PasswordResetToken old = new PasswordResetToken();
        when(users.findByEmail("alice@example.com")).thenReturn(Optional.of(alice));
        when(resets.findByUserIdAndUsedAtIsNull(alice.getId())).thenReturn(List.of(old));

        service.forgotPassword(" Alice@Example.com ");

        assertThat(old.getUsedAt()).isNotNull();
        ArgumentCaptor<PasswordResetToken> saved = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(resets).save(saved.capture());
        assertThat(Duration.between(saved.getValue().getCreatedAt(), saved.getValue().getExpiresAt()))
                .isEqualTo(Duration.ofHours(1));
        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        verify(mail).send(eq(home), eq("alice@example.com"), anyString(), contains("expires in 1 hour"), link.capture());
        assertThat(link.getValue()).startsWith("https://olympus.example/reset-password?token=");
        String raw = link.getValue().substring(link.getValue().indexOf('=') + 1);
        assertThat(saved.getValue().getTokenHash()).isEqualTo(TokenHasher.sha256(raw));
        verify(audit).record(any(), eq("User"), eq(alice.getId()), eq("PASSWORD_FORGOT"), any());
    }

    @Test
    void forgotPasswordIsSilentForUnknownLockedOrBlankEmails() {
        AppUser locked = user("bob", null);
        locked.setStatus(RecordStatus.LOCKED);
        when(users.findByEmail("bob@example.com")).thenReturn(Optional.of(locked));
        when(users.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        service.forgotPassword(null);
        service.forgotPassword(" ");
        service.forgotPassword("nobody@example.com");
        service.forgotPassword("bob@example.com");

        verify(resets, never()).save(any());
        verify(mail, never()).send(any(), any(), any(), any(), any());
    }

    @Test
    void forgotPasswordWithoutPublicUrlOrTenantStillWorks() {
        props.setPublicUrl(null);
        AppUser orphan = user("carl", null);
        when(users.findByEmail("carl@example.com")).thenReturn(Optional.of(orphan));
        when(resets.findByUserIdAndUsedAtIsNull(orphan.getId())).thenReturn(List.of());

        service.forgotPassword("carl@example.com");

        verify(mail).send(eq(null), eq("carl@example.com"), anyString(), anyString(),
                org.mockito.ArgumentMatchers.startsWith("/reset-password?token="));
    }

    private PasswordResetToken resetToken(String raw, Instant expiresAt, Instant usedAt, UUID userId) {
        PasswordResetToken t = new PasswordResetToken();
        t.setUserId(userId);
        t.setTokenHash(TokenHasher.sha256(raw));
        t.setExpiresAt(expiresAt);
        t.setUsedAt(usedAt);
        when(resets.findByTokenHash(TokenHasher.sha256(raw))).thenReturn(Optional.of(t));
        return t;
    }

    @Test
    void resetPasswordConsumesTheTokenAndRevokesSessions() {
        PasswordResetToken t = resetToken("good", Instant.now().plusSeconds(60), null, alice.getId());

        service.resetPassword("good", "new-password");

        assertThat(alice.getPasswordHash()).isEqualTo("enc:new-password");
        assertThat(t.getUsedAt()).isNotNull();
        verify(refreshTokens).revokeAllForUser(eq(alice.getId()), any());
        verify(users).save(alice);
        verify(audit).record(any(), eq("User"), eq(alice.getId()), eq("PASSWORD_RESET"), any());
    }

    @Test
    void resetPasswordRejectsBadTokens() {
        resetToken("used", Instant.now().plusSeconds(60), Instant.now(), alice.getId());
        resetToken("expired", Instant.now().minusSeconds(1), null, alice.getId());
        resetToken("noexpiry", null, null, alice.getId());
        resetToken("ghost", Instant.now().plusSeconds(60), null, UUID.randomUUID());
        when(resets.findByTokenHash(TokenHasher.sha256("missing"))).thenReturn(Optional.empty());

        for (String raw : List.of("used", "expired", "noexpiry", "ghost", "missing")) {
            assertThatThrownBy(() -> service.resetPassword(raw, "new-password"))
                    .as(raw).hasMessageContaining("Invalid or expired token");
        }
        assertThatThrownBy(() -> service.resetPassword("good", "short")).hasMessageContaining("8 characters");
        verify(users, never()).save(any());
    }

    @Test
    void resetPasswordWorksForUserWithoutTenant() {
        AppUser orphan = user("dora", null);
        when(users.findById(orphan.getId())).thenReturn(Optional.of(orphan));
        resetToken("tok", Instant.now().plusSeconds(60), null, orphan.getId());
        service.resetPassword("tok", "new-password");
        verify(users).save(orphan);
    }

    @Test
    void switchTenantNeedsAnAccessibleTargetAndManagersGetPreciseErrors() {
        signIn(alice.getId(), home, false);
        assertThatThrownBy(() -> service.switchTenant(acme.getId(), null, null))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN))
                .hasMessageContaining("not authorized");

        // TENANT_MANAGER comes from the stored account, not from the (possibly stale) token.
        alice.getPermissions().add("TENANT_MANAGER");
        var r = service.switchTenant(acme.getId(), "ip", "ua");
        assertThat(r.user().tenant().key()).isEqualTo("acme");
        verify(audit).record(any(), eq("User"), eq(alice.getId()), eq("SWITCH_TENANT"), eq("tenant=acme"));

        assertThatThrownBy(() -> service.switchTenant(UUID.randomUUID(), null, null)).hasMessageContaining("not found");
        acme.setStatus(RecordStatus.LOCKED);
        assertThatThrownBy(() -> service.switchTenant(acme.getId(), null, null)).hasMessageContaining("not active");
    }

    @Test
    void switchTenantRejectsMissingOrLockedCaller() {
        signIn(UUID.randomUUID(), home, false, "TENANT_MANAGER");
        assertThatThrownBy(() -> service.switchTenant(acme.getId(), null, null)).hasMessageContaining("Invalid refresh");
        signIn(alice.getId(), home, false, "TENANT_MANAGER");
        alice.setStatus(RecordStatus.LOCKED);
        assertThatThrownBy(() -> service.switchTenant(acme.getId(), null, null)).hasMessageContaining("Invalid refresh");
    }

    @Test
    void reissueHomeSessionRejectsInactiveStates() {
        signIn(alice.getId(), home, false);
        alice.setTenant(null);
        assertThatThrownBy(() -> service.reissueHomeSession(null, null)).hasMessageContaining("Invalid refresh");
        alice.setTenant(acme);
        acme.setStatus(RecordStatus.LOCKED);
        assertThatThrownBy(() -> service.reissueHomeSession(null, null)).hasMessageContaining("Invalid refresh");
        acme.setStatus(RecordStatus.ACTIVE);
        alice.setStatus(RecordStatus.LOCKED);
        assertThatThrownBy(() -> service.reissueHomeSession(null, null)).hasMessageContaining("Invalid refresh");
        signIn(UUID.randomUUID(), home, false);
        assertThatThrownBy(() -> service.reissueHomeSession(null, null)).hasMessageContaining("Invalid refresh");
    }

    @Test
    void loginTreatsCorruptHashesAndNullPasswordsAsInvalid() {
        when(users.findByUsername(anyString())).thenReturn(Optional.empty());
        when(users.findByEmail(anyString())).thenReturn(Optional.empty());
        when(users.findByUsername("alice")).thenReturn(Optional.of(alice));
        alice.setPasswordHash("corrupt");
        when(encoder.matches("pw", "corrupt")).thenThrow(new IllegalArgumentException("bad hash"));

        assertThatThrownBy(() -> service.login("alice", "pw", null, null, null)).hasMessageContaining("Invalid credentials");
        assertThatThrownBy(() -> service.login("alice", null, null, null, null)).hasMessageContaining("Invalid credentials");
        assertThatThrownBy(() -> service.login(null, "pw", null, null, null)).hasMessageContaining("Invalid credentials");
        alice.setPasswordHash(" ");
        assertThatThrownBy(() -> service.login("alice", "pw", null, null, null)).hasMessageContaining("Invalid credentials");
        alice.setPasswordHash("hash");
        alice.setTenant(null);
        when(encoder.matches("pw", "hash")).thenReturn(true);
        assertThatThrownBy(() -> service.login("alice", "pw", null, null, null)).hasMessageContaining("Invalid credentials");
    }

    @Test
    void loginWithoutIpRecordsAnEmptyIp() {
        when(users.findByUsername("alice")).thenReturn(Optional.of(alice));
        alice.setPasswordHash("hash");
        when(encoder.matches("pw", "hash")).thenReturn(true);
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.login("alice", "pw", " ", null, null);

        verify(audit).record(any(), eq("User"), eq(alice.getId()), eq("LOGIN"), eq("ip="));
    }
}
