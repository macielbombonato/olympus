package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import net.bombonato.olympus.auth.config.SsoProperties;
import net.bombonato.olympus.auth.domain.SsoProvider;

/** Mock IdP guard + highlighted log; the claim is only trusted for that, never to grant anything. */
class SsoMockSupportTest {

    private final SsoProperties props = new SsoProperties();
    private final SsoMockSupport mock = new SsoMockSupport(props);
    private final SsoProvider provider = SsoTestFixture.globalProvider("mock");
    private final Logger logger = (Logger) LoggerFactory.getLogger(SsoMockSupport.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level previous;

    @BeforeEach
    void captureLog() {
        previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(appender);
        logger.setLevel(previous);
    }

    private List<String> messages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void readsTheMockClaimFromTheIdTokenAndTreatsARealIdpAsNotMock() {
        OidcIdToken mockToken = OidcIdToken.withTokenValue("t").subject("s").claim("email", "a@x.com")
                .claim(SsoClaims.MOCK_CLAIM, "okta").build();
        OidcIdToken realToken = OidcIdToken.withTokenValue("t").subject("s").claim("email", "a@x.com").build();

        SsoClaims mocked = SsoClaims.from(new DefaultOidcUser(List.of(), mockToken));
        SsoClaims real = SsoClaims.from(new DefaultOidcUser(List.of(), realToken));

        assertThat(mocked.mockIdp()).isEqualTo("okta");
        assertThat(mocked.isMock()).isTrue();
        assertThat(real.mockIdp()).isNull();
        assertThat(real.isMock()).isFalse();
        assertThat(new SsoClaims("s", "a@x.com", true, null, " ").isMock()).isFalse();
    }

    @Test
    void refusesAMockTokenUnlessTheDevelopmentSwitchIsOn() {
        SsoClaims claims = new SsoClaims("s", "a@x.com", true, null, "okta");

        assertThatThrownBy(() -> mock.requireAllowed(provider, claims))
                .isInstanceOfSatisfying(SsoFlowException.class, ex -> assertThat(ex.error()).isEqualTo(SsoError.NOT_ALLOWED));
        assertThat(messages()).anyMatch(m -> m.contains("SSO MOCK token REFUSED") && m.contains("mock"));

        props.setAllowInsecureIssuer(true);
        mock.requireAllowed(provider, claims);
    }

    @Test
    void realTokensAreNeverAffectedByTheMockGuard() {
        mock.requireAllowed(provider, new SsoClaims("s", "a@x.com", true, null));
        mock.announce(provider, new SsoClaims("s", "a@x.com", true, null));

        assertThat(messages()).isEmpty();
    }

    @Test
    void announcesAMockLoginInAHighlightedLogBlockWithoutLettingValuesForgeLines() {
        mock.announce(provider, new SsoClaims("s", "dev@x.com\nFORGED LINE", true, null, "google"));

        assertThat(messages()).singleElement().satisfies(m -> {
            assertThat(m).contains("USUARIO AUTENTICADO VIA SSO MOCK").contains("dev@x.com FORGED LINE")
                    .contains("Provedor Olympus: mock").contains("IdP simulado: google").contains("#".repeat(78));
            assertThat(m).doesNotContain("\nFORGED LINE");
        });
        assertThat(appender.list.getFirst().getLevel()).isEqualTo(Level.WARN);
    }

    @Test
    void announceToleratesAMissingEmail() {
        mock.announce(provider, new SsoClaims("s", null, false, null, "okta"));

        assertThat(messages()).singleElement().satisfies(m -> assertThat(m).contains("Usuario: -"));
    }
}
