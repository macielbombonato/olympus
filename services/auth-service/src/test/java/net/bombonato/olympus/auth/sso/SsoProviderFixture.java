package net.bombonato.olympus.auth.sso;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.bombonato.olympus.auth.AuthTestData;
import net.bombonato.olympus.auth.api.SsoProviderRequest;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.config.SsoProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.repo.SsoProviderRepository;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.common.audit.AuditPublisher;

/** {@link SsoProviderService} over an in-memory provider list and the tenants of {@link SsoTestFixture}. */
final class SsoProviderFixture {

    final SsoTestFixture base = new SsoTestFixture();
    final SsoProviderRepository providers = mock(SsoProviderRepository.class);
    final List<SsoProvider> stored = new ArrayList<>();
    final CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
    final AuthProperties authProps = new AuthProperties();
    final SsoProperties ssoProps = new SsoProperties();
    final AuditPublisher audit = mock(AuditPublisher.class);

    SsoProviderFixture() {
        authProps.setPublicUrl("https://olympus.example/");
        when(providers.findAll()).thenAnswer(inv -> List.copyOf(stored));
        when(providers.findById(any())).thenAnswer(inv -> stored.stream()
                .filter(p -> p.getId().equals(inv.getArgument(0))).findFirst());
        when(providers.save(any())).thenAnswer(inv -> {
            SsoProvider p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(UUID.randomUUID());
                stored.add(p);
            }
            return p;
        });
    }

    SsoProviderService service() {
        return new SsoProviderService(providers, base.users, base.tenants, base.tenantAccess, crypto,
                new SsoUrls(authProps), ssoProps, audit);
    }

    SsoProvider store(SsoProvider provider) {
        stored.add(provider);
        return provider;
    }

    /** Signs in {@code user} with the given permissions (root when {@code root}). */
    void signIn(AppUser user, boolean root, String... permissions) {
        AuthTestData.signIn(user.getId(), user.getTenant(), root, permissions);
        when(base.users.findById(user.getId())).thenReturn(Optional.of(user));
    }

    static SsoProviderRequest request(String key, boolean global, UUID tenantId, String secret) {
        return new SsoProviderRequest(key, null, "Okta " + key, "https://acme.okta.com/oauth2/default", "client-id",
                secret, "email profile", true, global, tenantId, null);
    }
}
