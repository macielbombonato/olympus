package net.bombonato.olympus.sdk.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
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

class HttpPlatformClientTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String ME = """
            {"id":"22222222-2222-2222-2222-222222222222","username":"ada","name":"Ada","email":"ada@x.io",
             "mobile":null,"locale":"pt-BR","avatarFileId":null,"root":false,"permissions":["EXAMPLE_TASK_READ"],
             "groups":[{"id":"33333333-3333-3333-3333-333333333333","name":"Staff"}],
             "tenant":{"id":"11111111-1111-1111-1111-111111111111","key":"acme","name":"ACME","appName":"Acme Portal","paletteId":"forest",
                       "showAds":false,"adClient":null,"adSlot":null,"analyticsId":null},
             "signInCount":3}
            """;

    private MockRestServiceServer server;
    private HttpPlatformClient client;
    private final MutableClock clock = new MutableClock();

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://auth-service:8081");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpPlatformClient(builder.build(), Duration.ofSeconds(30), clock);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("tok-1")
                .header("alg", "RS256").subject("22222222-2222-2222-2222-222222222222").build()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void forwardsTheCallerTokenAndMapsTenantAndProfile() {
        server.expect(ExpectedCount.once(), requestTo("http://auth-service:8081/me"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer tok-1"))
                .andRespond(withSuccess(ME, MediaType.APPLICATION_JSON));

        UserProfile user = inTenant(TENANT, client::currentUser);
        TenantInfo tenant = inTenant(TENANT, client::currentTenant);

        assertThat(user.username()).isEqualTo("ada");
        assertThat(user.locale()).isEqualTo("pt-BR");
        assertThat(user.groups()).containsExactly("Staff");
        assertThat(user.permissions()).containsExactly("EXAMPLE_TASK_READ");
        assertThat(tenant).isEqualTo(new TenantInfo(TENANT, "acme", "ACME", "Acme Portal", "forest"));
        server.verify();
    }

    @Test
    void cacheExpires() {
        server.expect(ExpectedCount.twice(), requestTo("http://auth-service:8081/me"))
                .andRespond(withSuccess(ME, MediaType.APPLICATION_JSON));
        inTenant(TENANT, client::currentUser);
        clock.advance(Duration.ofSeconds(31));
        inTenant(TENANT, client::currentUser);
        server.verify();
    }

    @Test
    void refusesAProfileOfAnotherTenant() {
        server.expect(requestTo("http://auth-service:8081/me")).andRespond(withSuccess(ME, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> inTenant(UUID.randomUUID(), client::currentTenant))
                .isInstanceOf(PlatformUnavailableException.class);
    }

    @Test
    void mapsPlatformErrors() {
        server.expect(requestTo("http://auth-service:8081/me")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> inTenant(TENANT, client::currentUser)).isInstanceOf(AccessDeniedException.class);
        server.reset();
        server.expect(requestTo("http://auth-service:8081/me")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> inTenant(TENANT, client::currentUser)).isInstanceOf(PlatformUnavailableException.class);
    }

    private static <T> T inTenant(UUID tenant, Supplier<T> call) {
        return TenantContext.callAs(tenant, call);
    }

    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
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
