package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.api.PublicSsoProvider;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.Tenant;

/** Pre-login list: enabled globals + the typed tenant's providers when that tenant is effectively active. */
class SsoPublicProvidersTest {

    private final SsoProviderFixture fx = new SsoProviderFixture();
    private final Tenant master = fx.base.addTenant("master", RecordStatus.ACTIVE);
    private final Tenant acme = fx.base.addTenant("acme", RecordStatus.ACTIVE);

    SsoPublicProvidersTest() {
        acme.setParentTenantId(master.getId());
        SsoProvider salesforce = SsoTestFixture.globalProvider("salesforce");
        salesforce.setDisplayName("Salesforce");
        SsoProvider google = SsoTestFixture.globalProvider("google");
        google.setDisplayName("Google");
        SsoProvider disabled = SsoTestFixture.globalProvider("disabled");
        disabled.setEnabled(false);
        SsoProvider okta = SsoTestFixture.tenantProvider("okta", acme);
        okta.setDisplayName("Okta");
        fx.store(salesforce);
        fx.store(google);
        fx.store(disabled);
        fx.store(okta);
    }

    @Test
    void exposesOnlyKeyLabelAndStartUrl() {
        assertThat(Arrays.stream(PublicSsoProvider.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("key", "displayName", "startUrl");
    }

    @Test
    void withoutTenantOnlyEnabledGlobalsInAlphabeticalOrder() {
        assertThat(fx.service().publicProviders(null))
                .containsExactly(new PublicSsoProvider("google", "Google", "/api/auth/sso/google/start"),
                        new PublicSsoProvider("salesforce", "Salesforce", "/api/auth/sso/salesforce/start"));
    }

    @Test
    void activeTenantAddsItsProvidersAndGlobalsCarryTheTenant() {
        assertThat(fx.service().publicProviders(" ACME "))
                .containsExactly(new PublicSsoProvider("google", "Google", "/api/auth/sso/google/start?tenant=acme"),
                        new PublicSsoProvider("okta", "Okta", "/api/auth/sso/okta/start"),
                        new PublicSsoProvider("salesforce", "Salesforce", "/api/auth/sso/salesforce/start?tenant=acme"));
    }

    @Test
    void blockedOrUnknownTenantsAnswerLikeNoTenant() {
        master.setStatus(RecordStatus.LOCKED);

        assertThat(fx.service().publicProviders("acme")).extracting(PublicSsoProvider::key).containsExactly("google", "salesforce");
        assertThat(fx.service().publicProviders("nope")).extracting(PublicSsoProvider::key).containsExactly("google", "salesforce");
        assertThat(fx.service().publicProviders("bad key!")).extracting(PublicSsoProvider::startUrl)
                .allMatch(url -> !url.contains("?"));
    }
}
