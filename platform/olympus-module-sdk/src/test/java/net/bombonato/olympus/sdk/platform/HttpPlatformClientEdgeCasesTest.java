package net.bombonato.olympus.sdk.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import net.bombonato.olympus.sdk.tenant.TenantContext;

class HttpPlatformClientEdgeCasesTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String MINIMAL = """
            {"id":"22222222-2222-2222-2222-222222222222","username":"ada","root":true,
             "tenant":{"id":"11111111-1111-1111-1111-111111111111","key":"acme"}}
            """;

    private MockRestServiceServer server;
    private HttpPlatformClient client;
    private final MovableClock clock = new MovableClock();

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://auth");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpPlatformClient(builder.build(), Duration.ofSeconds(30), clock);
        login("tok");
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String token) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue(token)
                .header("alg", "RS256").subject("22222222-2222-2222-2222-222222222222").build(), List.of()));
    }

    private UserProfile call() {
        return TenantContext.callAs(TENANT, client::currentUser);
    }

    @Test
    void missingTokenIsDenied() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(this::call).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void nullListsBecomeEmpty() {
        server.expect(requestTo("http://auth/me")).andRespond(withSuccess(MINIMAL, MediaType.APPLICATION_JSON));
        UserProfile profile = call();
        assertThat(profile.groups()).isEmpty();
        assertThat(profile.permissions()).isEmpty();
        assertThat(profile.root()).isTrue();
    }

    @Test
    void emptyProfileOrMissingTenantIsAPlatformError() {
        server.expect(requestTo("http://auth/me")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(this::call).hasMessageContaining("empty profile");
        server.reset();
        server.expect(requestTo("http://auth/me")).andRespond(withSuccess(
                "{\"id\":\"22222222-2222-2222-2222-222222222222\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(this::call).hasMessageContaining("does not match");
    }

    @Test
    void forbiddenAndOtherClientErrors() {
        server.expect(requestTo("http://auth/me")).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(this::call).isInstanceOf(AccessDeniedException.class);
        server.reset();
        server.expect(requestTo("http://auth/me")).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThatThrownBy(this::call).isInstanceOf(PlatformUnavailableException.class)
                .hasMessageContaining("answered");
    }

    @Test
    void fullCacheDropsExpiredEntriesFirstThenEverything() {
        server.expect(ExpectedCount.manyTimes(), requestTo("http://auth/me"))
                .andRespond(withSuccess(MINIMAL, MediaType.APPLICATION_JSON));
        for (int i = 0; i < HttpPlatformClient.MAX_ENTRIES; i++) {
            login("tok-" + i);
            call();
        }
        clock.advance(Duration.ofMinutes(1));
        login("after-expiry");
        assertThat(call().username()).isEqualTo("ada");

        for (int i = 0; i < HttpPlatformClient.MAX_ENTRIES; i++) {
            login("again-" + i);
            call();
        }
        login("overflow");
        assertThat(call().username()).isEqualTo("ada");
    }

    static final class MovableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
