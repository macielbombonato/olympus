package net.bombonato.olympus.auth.sso;

import static net.bombonato.olympus.auth.sso.SsoProviderFixture.request;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.api.SsoProviderResponse;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.Tenant;

/** The client secret is encrypted at rest, never returned, and kept when an update leaves it blank. */
class SsoProviderSecretTest {

    private final SsoProviderFixture fx = new SsoProviderFixture();
    private final Tenant home = fx.base.addTenant("default", RecordStatus.ACTIVE);
    private final AppUser admin = fx.base.addUser("admin", home);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void responseHasNoSecretFieldOnlyAFlag() {
        assertThat(Arrays.stream(SsoProviderResponse.class.getRecordComponents()).map(RecordComponent::getName))
                .contains("clientSecretSet")
                .noneMatch(name -> name.equalsIgnoreCase("clientSecret") || name.contains("Enc"));
    }

    @Test
    void secretIsEncryptedAndBlankUpdateKeepsIt() {
        fx.signIn(admin, true);
        SsoProviderService service = fx.service();

        var created = service.create(request("okta", false, home.getId(), " top-secret "));
        SsoProvider stored = fx.stored.get(0);
        String encrypted = stored.getClientSecretEnc();

        assertThat(created.clientSecretSet()).isTrue();
        assertThat(created.toString()).doesNotContain("top-secret");
        assertThat(encrypted).doesNotContain("top-secret");
        assertThat(fx.crypto.decrypt(encrypted)).isEqualTo("top-secret");

        var updated = service.update(created.id(), request("okta", false, home.getId(), "  "));
        assertThat(updated.clientSecretSet()).isTrue();
        assertThat(stored.getClientSecretEnc()).isEqualTo(encrypted);

        service.update(created.id(), request("okta", false, home.getId(), "rotated"));
        assertThat(fx.crypto.decrypt(stored.getClientSecretEnc())).isEqualTo("rotated");
    }

    @Test
    void noSecretMeansAPublicClient() {
        fx.signIn(admin, true);

        var created = fx.service().create(request("pkce", false, home.getId(), null));

        assertThat(created.clientSecretSet()).isFalse();
        assertThat(fx.stored.get(0).getClientSecretEnc()).isNull();
    }

    @Test
    void responseCarriesTheRedirectUriAndNormalizedScopes() {
        fx.signIn(admin, true);

        var created = fx.service().create(request("okta", false, home.getId(), "s"));

        assertThat(created.redirectUri()).isEqualTo("https://olympus.example/api/auth/sso/okta/callback");
        assertThat(created.scopes()).isEqualTo("openid email profile");
        assertThat(created.type()).isEqualTo("OIDC");
    }
}
