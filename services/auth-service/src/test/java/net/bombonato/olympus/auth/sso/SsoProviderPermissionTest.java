package net.bombonato.olympus.auth.sso;

import static net.bombonato.olympus.auth.sso.SsoProviderFixture.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.common.web.ApiException;

/** SSO_GLOBAL_MANAGE gates the global flag; tenant providers follow the operator's accessible tenants. */
class SsoProviderPermissionTest {

    private final SsoProviderFixture fx = new SsoProviderFixture();
    private final Tenant home = fx.base.addTenant("default", RecordStatus.ACTIVE);
    private final Tenant other = fx.base.addTenant("other", RecordStatus.ACTIVE);
    private final AppUser admin = fx.base.addUser("admin", home);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void assertStatus(Runnable action, HttpStatus status) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(status));
    }

    @Test
    void tenantAdminCreatesAProviderForHisTenantButCannotSetGlobal() {
        fx.signIn(admin, false, "SSO_MANAGE");
        SsoProviderService service = fx.service();

        var created = service.create(request("okta", false, home.getId(), "s3cret"));

        assertThat(created.global()).isFalse();
        assertThat(created.tenantKey()).isEqualTo("default");
        assertThat(created.editable()).isTrue();
        assertStatus(() -> service.create(request("google", true, null, "s")), HttpStatus.FORBIDDEN);
        assertStatus(() -> service.update(created.id(), request("okta", true, null, "")), HttpStatus.FORBIDDEN);
        assertThat(fx.stored).singleElement().satisfies(p -> assertThat(p.isGlobal()).isFalse());
    }

    @Test
    void globalProviderIsReadOnlyWithoutTheGlobalPermission() {
        SsoProvider google = fx.store(SsoTestFixture.globalProvider("google"));
        fx.signIn(admin, false, "SSO_MANAGE");
        SsoProviderService service = fx.service();

        assertThat(service.list()).singleElement().satisfies(p -> assertThat(p.editable()).isFalse());
        assertStatus(() -> service.update(google.getId(), request("google", false, home.getId(), "")), HttpStatus.FORBIDDEN);
        assertStatus(() -> service.delete(google.getId()), HttpStatus.FORBIDDEN);
        verify(fx.providers, never()).delete(any());
        assertThat(google.isGlobal()).isTrue();
    }

    @Test
    void globalPermissionAllowsCreatingEditingAndDeletingGlobalProviders() {
        fx.signIn(admin, false, "SSO_MANAGE", "SSO_GLOBAL_MANAGE");
        SsoProviderService service = fx.service();

        var created = service.create(request("google", true, home.getId(), "s"));
        assertThat(created.global()).isTrue();
        assertThat(created.tenantId()).isNull();
        assertThat(service.update(created.id(), request("google", false, home.getId(), "")).global()).isFalse();

        service.delete(created.id());
        verify(fx.providers).delete(any());
    }

    @Test
    void tenantsOutsideTheOperatorsAccessAreForbiddenOrInvisible() {
        SsoProvider foreign = fx.store(SsoTestFixture.tenantProvider("foreign", other));
        fx.signIn(admin, false, "SSO_MANAGE");
        SsoProviderService service = fx.service();

        assertStatus(() -> service.create(request("okta", false, other.getId(), "s")), HttpStatus.FORBIDDEN);
        assertThat(service.list()).isEmpty();
        assertStatus(() -> service.get(foreign.getId()), HttpStatus.NOT_FOUND);
        assertStatus(() -> service.update(foreign.getId(), request("foreign", false, home.getId(), "")), HttpStatus.NOT_FOUND);
    }

    @Test
    void rootSeesEveryActiveTenantProvider() {
        fx.store(SsoTestFixture.tenantProvider("foreign", other));
        admin.setSystemUser(true);
        fx.signIn(admin, true);

        assertThat(fx.service().list()).extracting(p -> p.key()).containsExactly("foreign");
    }

    @Test
    void tenantProviderNeedsATenant() {
        fx.signIn(admin, true);

        assertStatus(() -> fx.service().create(request("okta", false, null, "s")), HttpStatus.BAD_REQUEST);
    }
}
