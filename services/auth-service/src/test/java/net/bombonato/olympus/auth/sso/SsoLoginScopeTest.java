package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.common.web.ApiException;

/** User status, effective tenant status and provider scope go through AuthService/TenantAccessService. */
class SsoLoginScopeTest {

    private final SsoTestFixture fx = new SsoTestFixture();
    private final Tenant home = fx.addTenant("default", RecordStatus.ACTIVE);
    private final Tenant master = fx.addTenant("master", RecordStatus.ACTIVE);
    private final Tenant child = fx.addTenant("child", RecordStatus.ACTIVE);
    private final Tenant other = fx.addTenant("other", RecordStatus.ACTIVE);
    private final AppUser alice = fx.addUser("alice", home);

    SsoLoginScopeTest() {
        child.setParentTenantId(master.getId());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private SsoClaims claims() {
        return new SsoClaims("sub", alice.getEmail(), true, null);
    }

    private void assertNotAllowed(SsoProvider provider, String tenantKey) {
        clearInvocations(fx.identities);
        assertThatThrownBy(() -> fx.loginService().complete(provider, claims(), tenantKey, "ip", "ua"))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.NOT_ALLOWED));
        verify(fx.identities, never()).save(any());
    }

    @Test
    void globalProviderLandsOnTheHomeTenantAndAuditsTheProvider() {
        var tokens = fx.loginService().complete(SsoTestFixture.globalProvider("google"), claims(), null, "1.2.3.4", "ua");

        assertThat(tokens.user().tenant().key()).isEqualTo("default");
        verify(fx.refreshTokens).issue(eq(alice.getId()), eq(home.getId()), any(), any(), any(), eq("ua"), eq("1.2.3.4"));
        verify(fx.audit).record(eq("auth-service"), eq("User"), eq(alice.getId()), eq("LOGIN"), contains("sso=google"));
        assertThat(alice.getSignInCount()).isEqualTo(1);
    }

    @Test
    void globalProviderHonoursATypedTenantOnlyWhenTheUserMayEnterIt() {
        alice.getAuthorizedTenants().add(master);

        var tokens = fx.loginService().complete(SsoTestFixture.globalProvider("google"), claims(), "child", "ip", "ua");

        assertThat(tokens.user().tenant().key()).isEqualTo("child");
        assertNotAllowed(SsoTestFixture.globalProvider("google"), "other");
        assertNotAllowed(SsoTestFixture.globalProvider("google"), "missing");
    }

    @Test
    void tenantProviderIssuesTheSessionInItsTenantForAuthorizedUsers() {
        alice.getAuthorizedTenants().add(other);

        var tokens = fx.loginService().complete(SsoTestFixture.tenantProvider("okta", other), claims(), "default", "ip", "ua");

        assertThat(tokens.user().tenant().key()).isEqualTo("other");
    }

    @Test
    void tenantProviderRefusesUsersNotAuthorizedInItsTenant() {
        assertNotAllowed(SsoTestFixture.tenantProvider("okta", other), null);
    }

    @Test
    void lockedUserIsRefused() {
        alice.setStatus(RecordStatus.LOCKED);

        assertNotAllowed(SsoTestFixture.globalProvider("google"), null);
    }

    @Test
    void effectivelyBlockedTenantIsRefusedEvenWhenItsOwnStatusIsActive() {
        alice.getAuthorizedTenants().add(child);
        master.setStatus(RecordStatus.LOCKED);

        assertNotAllowed(SsoTestFixture.tenantProvider("okta", child), null);
        assertNotAllowed(SsoTestFixture.globalProvider("google"), "child");
    }

    @Test
    void rootHasNoTenantBypassBeyondEffectivelyActiveTenants() {
        alice.setSystemUser(true);
        master.setStatus(RecordStatus.LOCKED);

        assertThat(fx.loginService().complete(SsoTestFixture.tenantProvider("okta", other), claims(), null, "ip", "ua")
                .user().tenant().key()).isEqualTo("other");
        assertNotAllowed(SsoTestFixture.tenantProvider("okta", child), null);
    }

    @Test
    void ssoLoginWithoutAUserIsInvalid() {
        assertThatThrownBy(() -> fx.auth.ssoLogin(null, null, null, "google", "ip", "ua"))
                .isInstanceOf(ApiException.class);
    }
}
