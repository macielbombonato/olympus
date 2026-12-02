package net.bombonato.olympus.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class SsoEntitiesTest {

    @Test
    void identityKeepsItsLinkAndStampsCreationOnce() {
        SsoIdentity identity = new SsoIdentity();
        UUID id = UUID.randomUUID();
        UUID provider = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        identity.setId(id);
        identity.setProviderId(provider);
        identity.setUserId(user);
        identity.setExternalSubject("sub");

        identity.onCreate();
        Instant created = identity.getCreatedAt();
        identity.onCreate();

        assertThat(identity.getId()).isEqualTo(id);
        assertThat(identity.getProviderId()).isEqualTo(provider);
        assertThat(identity.getUserId()).isEqualTo(user);
        assertThat(identity.getExternalSubject()).isEqualTo("sub");
        assertThat(created).isNotNull().isEqualTo(identity.getCreatedAt());
    }

    @Test
    void providerDefaultsToADisabledTenantScopedOidcClient() {
        SsoProvider provider = new SsoProvider();

        assertThat(provider.getType()).isEqualTo(SsoProviderType.OIDC);
        assertThat(provider.getScopes()).isEqualTo("openid email profile");
        assertThat(provider.isEnabled()).isFalse();
        assertThat(provider.isGlobal()).isFalse();
    }
}
