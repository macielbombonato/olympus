package net.bombonato.olympus.auth.sso;

import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.PasswordResetTokenRepository;
import net.bombonato.olympus.auth.repo.SsoIdentityRepository;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.repo.UserRepository;
import net.bombonato.olympus.auth.security.ActiveKey;
import net.bombonato.olympus.auth.security.IssuedRefresh;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.RefreshTokenService;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.service.AuthService;
import net.bombonato.olympus.auth.service.MailService;
import net.bombonato.olympus.auth.tenancy.TenantAccessService;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;

/** A real {@link AuthService} + {@link TenantAccessService} over mocked repositories, for the SSO login rules. */
final class SsoTestFixture {

    final UserRepository users = mock(UserRepository.class);
    final TenantRepository tenants = mock(TenantRepository.class);
    final SsoIdentityRepository identities = mock(SsoIdentityRepository.class);
    final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    final AuditPublisher audit = mock(AuditPublisher.class);
    final List<Tenant> allTenants = new ArrayList<>();
    final PermissionResolver resolver = new PermissionResolver();
    final TenantAccessService tenantAccess = new TenantAccessService(tenants, resolver);
    final AuthService auth;

    SsoTestFixture() {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("hash");
        JwtService jwt = mock(JwtService.class);
        when(jwt.issue(any(), nullable(RSAPrivateKey.class), any())).thenReturn("access");
        SigningKeyProvider keys = mock(SigningKeyProvider.class);
        when(keys.current()).thenReturn(new ActiveKey("kid", null, null));
        when(refreshTokens.issue(any(), any(), nullable(UUID.class), any(), any(), nullable(String.class),
                nullable(String.class))).thenAnswer(inv -> new IssuedRefresh(UUID.randomUUID(), "refresh-raw",
                        UUID.randomUUID(), inv.getArgument(0), inv.getArgument(1), Instant.now().plusSeconds(60)));
        when(tenants.findAll()).thenAnswer(inv -> List.copyOf(allTenants));
        when(tenants.findById(any())).thenAnswer(inv -> allTenants.stream()
                .filter(t -> t.getId().equals(inv.getArgument(0))).findFirst());
        when(tenants.findByKey(anyString())).thenAnswer(inv -> allTenants.stream()
                .filter(t -> t.getKey().equals(inv.getArgument(0))).findFirst());
        auth = new AuthService(users, tenants, mock(PasswordResetTokenRepository.class), encoder, resolver, jwt, keys,
                refreshTokens, new AuthProperties(), new OlympusProperties(), audit, mock(MailService.class), tenantAccess);
    }

    Tenant addTenant(String key, RecordStatus status) {
        Tenant t = tenant(key, status);
        allTenants.add(t);
        return t;
    }

    AppUser addUser(String username, Tenant home) {
        AppUser u = user(username, home);
        when(users.findById(u.getId())).thenReturn(Optional.of(u));
        when(users.findByEmail(u.getEmail())).thenReturn(Optional.of(u));
        return u;
    }

    static SsoProvider globalProvider(String key) {
        SsoProvider p = new SsoProvider();
        p.setId(UUID.randomUUID());
        p.setKey(key);
        p.setDisplayName(key);
        p.setIssuerUri("https://issuer.example");
        p.setClientId("client");
        p.setEnabled(true);
        p.setGlobal(true);
        return p;
    }

    static SsoProvider tenantProvider(String key, Tenant tenant) {
        SsoProvider p = globalProvider(key);
        p.setGlobal(false);
        p.setTenantId(tenant.getId());
        return p;
    }

    SsoLoginService loginService() {
        return new SsoLoginService(identities, users, auth);
    }
}
