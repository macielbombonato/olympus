package net.bombonato.olympus.auth.sso;

import static net.bombonato.olympus.auth.sso.SsoProviderFixture.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.AuthTestData;
import net.bombonato.olympus.auth.api.SsoProviderRequest;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.common.web.ApiException;

class SsoProviderValidationTest {

    private final SsoProviderFixture fx = new SsoProviderFixture();
    private final Tenant home = fx.base.addTenant("default", RecordStatus.ACTIVE);
    private final AppUser admin = fx.base.addUser("admin", home);

    @BeforeEach
    void signIn() {
        fx.signIn(admin, true);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private SsoProviderRequest withIssuer(String issuer, String type) {
        return new SsoProviderRequest("okta", type, "Okta", issuer, "cid", "s", null, true, true, null, " ACME.com ");
    }

    private void assertStatus(SsoProviderRequest request, HttpStatus status) {
        assertThatThrownBy(() -> fx.service().create(request))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(status));
    }

    @Test
    void reservedOrMalformedKeysAreRejected() {
        assertStatus(request("providers", true, null, "s"), HttpStatus.BAD_REQUEST);
        assertStatus(request("session", true, null, "s"), HttpStatus.BAD_REQUEST);
        assertStatus(request("-bad", true, null, "s"), HttpStatus.BAD_REQUEST);
    }

    @Test
    void duplicateKeysConflict() {
        when(fx.providers.existsByKey("okta")).thenReturn(true);
        assertStatus(request("OKTA", true, null, "s"), HttpStatus.CONFLICT);

        var created = fx.service().create(request("other", true, null, "s"));
        when(fx.providers.existsByKeyAndIdNot("okta", created.id())).thenReturn(true);
        assertThatThrownBy(() -> fx.service().update(created.id(), request("okta", true, null, "")))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void issuerMustBeHttpsWithoutQueryUnlessInsecureIsAllowed() {
        assertStatus(withIssuer("http://localhost:8090/default", null), HttpStatus.BAD_REQUEST);
        assertStatus(withIssuer("https://idp.example/?x=1", null), HttpStatus.BAD_REQUEST);
        assertStatus(withIssuer("not a uri", null), HttpStatus.BAD_REQUEST);
        assertStatus(withIssuer("https:///nohost", null), HttpStatus.BAD_REQUEST);

        fx.ssoProps.setAllowInsecureIssuer(true);
        assertThat(fx.service().create(withIssuer("http://localhost:8090/default", "oidc")).issuerUri())
                .isEqualTo("http://localhost:8090/default");
    }

    @Test
    void typeIsOidcByDefaultAndUnknownTypesAreRejected() {
        assertStatus(withIssuer("https://idp.example", "saml"), HttpStatus.BAD_REQUEST);

        var created = fx.service().create(withIssuer("https://idp.example", " "));
        assertThat(created.type()).isEqualTo("OIDC");
        assertThat(created.allowedHostedDomain()).isEqualTo("acme.com");
    }

    @Test
    void unknownOperatorIsForbidden() {
        AuthTestData.signIn(UUID.randomUUID(), home, true);

        assertThatThrownBy(() -> fx.service().list())
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(HttpStatus.FORBIDDEN));
    }
}
