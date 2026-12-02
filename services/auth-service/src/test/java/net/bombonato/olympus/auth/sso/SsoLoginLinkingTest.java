package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;

import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.SsoIdentity;
import net.bombonato.olympus.auth.domain.SsoProvider;
import net.bombonato.olympus.auth.domain.Tenant;

/** Matching by subject, by verified e-mail, and never creating users. */
class SsoLoginLinkingTest {

    private final SsoTestFixture fx = new SsoTestFixture();
    private final Tenant home = fx.addTenant("default", RecordStatus.ACTIVE);
    private final AppUser alice = fx.addUser("alice", home);
    private final SsoProvider google = SsoTestFixture.globalProvider("google");

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void knownSubjectWinsEvenWhenTheIdpEmailChanged() {
        SsoIdentity link = new SsoIdentity();
        link.setUserId(alice.getId());
        when(fx.identities.findByProviderIdAndExternalSubject(google.getId(), "sub-1")).thenReturn(Optional.of(link));

        var tokens = fx.loginService().complete(google, new SsoClaims("sub-1", "other@x.com", false, null), null, "ip", "ua");

        assertThat(tokens.user().username()).isEqualTo("alice");
        verify(fx.users, never()).findByEmail(anyString());
        verify(fx.identities, never()).save(any());
    }

    @Test
    void firstLoginMatchesTheVerifiedEmailAndStoresTheSubject() {
        var tokens = fx.loginService().complete(google,
                new SsoClaims("sub-2", " ALICE@example.com ", true, null), null, "ip", "ua");

        assertThat(tokens.refreshToken()).isEqualTo("refresh-raw");
        ArgumentCaptor<SsoIdentity> saved = ArgumentCaptor.forClass(SsoIdentity.class);
        verify(fx.identities).save(saved.capture());
        assertThat(saved.getValue().getProviderId()).isEqualTo(google.getId());
        assertThat(saved.getValue().getExternalSubject()).isEqualTo("sub-2");
        assertThat(saved.getValue().getUserId()).isEqualTo(alice.getId());
    }

    @Test
    void unverifiedOrMissingEmailIsRefusedOnFirstLogin() {
        SsoLoginService service = fx.loginService();

        assertThatThrownBy(() -> service.complete(google, new SsoClaims("s", alice.getEmail(), false, null), null, "ip", "ua"))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.EMAIL_NOT_VERIFIED));
        assertThatThrownBy(() -> service.complete(google, new SsoClaims("s", null, true, null), null, "ip", "ua"))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.EMAIL_NOT_VERIFIED));
        verify(fx.identities, never()).save(any());
    }

    @Test
    void unknownEmailIsRefusedWithoutCreatingAUser() {
        assertThatThrownBy(() -> fx.loginService().complete(google,
                new SsoClaims("s", "nobody@example.com", true, null), null, "ip", "ua"))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.NOT_ALLOWED));
        verify(fx.users, never()).save(any());
        verify(fx.identities, never()).save(any());
    }

    @Test
    void linkToADeletedUserIsRefused() {
        SsoIdentity link = new SsoIdentity();
        link.setUserId(UUID.randomUUID());
        when(fx.identities.findByProviderIdAndExternalSubject(google.getId(), "gone")).thenReturn(Optional.of(link));

        assertThatThrownBy(() -> fx.loginService().complete(google, new SsoClaims("gone", null, false, null), null, "ip", "ua"))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.NOT_ALLOWED));
    }

    @Test
    void blankSubjectIsAnInvalidResponse() {
        assertThatThrownBy(() -> fx.loginService().complete(google, new SsoClaims(" ", alice.getEmail(), true, null), null, "ip", "ua"))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.INVALID_REQUEST));
    }

    @Test
    void hostedDomainMustMatchWhenConfigured() {
        google.setAllowedHostedDomain("acme.com");

        assertThatThrownBy(() -> fx.loginService().complete(google, new SsoClaims("s", alice.getEmail(), true, "evil.com"), null, "ip", "ua"))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.NOT_ALLOWED));
        assertThat(fx.loginService().complete(google, new SsoClaims("s", alice.getEmail(), true, "ACME.com"), null, "ip", "ua")
                .user().username()).isEqualTo("alice");
    }
}
