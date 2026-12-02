package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.security.CryptoService;

class SsoCookieCodecTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private final CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
    private final SsoCookieCodec codec = codecAt(NOW);

    private SsoCookieCodec codecAt(Instant instant) {
        return new SsoCookieCodec(crypto, new ObjectMapper(), Clock.fixed(instant, ZoneOffset.UTC));
    }

    private PendingLogin pending() {
        return new PendingLogin("google", "acme", "state-1", "nonce-1", "verifier-1", "https://idp/authorize", "cid",
                "https://olympus/api/auth/sso/google/callback", List.of("openid", "email"), codec.pendingExpiry());
    }

    @Test
    void pendingLoginRoundTripsAsAnOpaqueCookieValue() {
        String cookie = codec.encodePending(pending());

        assertThat(cookie).matches("[A-Za-z0-9_-]+").doesNotContain("state-1", "verifier-1");
        assertThat(codec.decodePending(cookie)).contains(pending());
    }

    @Test
    void expiredTamperedForeignOrMissingCookiesAreIgnored() {
        String cookie = codec.encodePending(pending());
        byte[] raw = Base64.getUrlDecoder().decode(cookie);
        raw[raw.length - 1] ^= 1;
        CryptoService otherKey = new CryptoService(Base64.getEncoder().encodeToString(new byte[32]));

        assertThat(codecAt(NOW.plus(SsoCookieCodec.PENDING_TTL)).decodePending(cookie)).isEmpty();
        assertThat(codec.decodePending(Base64.getUrlEncoder().withoutPadding().encodeToString(raw))).isEmpty();
        assertThat(new SsoCookieCodec(otherKey, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC)).decodePending(cookie)).isEmpty();
        assertThat(codec.decodePending(null)).isEmpty();
        assertThat(codec.decodePending("%%%")).isEmpty();
    }

    @Test
    void ticketCarriesTheRefreshTokenForTwoMinutes() {
        String ticket = codec.encodeTicket("refresh-raw");

        assertThat(codec.decodeTicket(ticket)).contains("refresh-raw");
        assertThat(codecAt(NOW.plus(SsoCookieCodec.TICKET_TTL)).decodeTicket(ticket)).isEmpty();
        assertThat(codec.decodeTicket(codec.encodeTicket(" "))).isEmpty();
    }

    @Test
    void pendingLoginRebuildsTheAuthorizationRequestForTheExchange() {
        var request = pending().toAuthorizationRequest();

        assertThat(request.getState()).isEqualTo("state-1");
        assertThat(request.getRedirectUri()).isEqualTo("https://olympus/api/auth/sso/google/callback");
        assertThat(request.<String>getAttribute("nonce")).isEqualTo("nonce-1");
        assertThat(request.<String>getAttribute("code_verifier")).isEqualTo("verifier-1");
        assertThat(request.<String>getAttribute("registration_id")).isEqualTo("google");
        assertThat(new PendingLogin("k", null, "s", null, null, "https://idp", "c", "https://r", null, 0)
                .toAuthorizationRequest().getAttributes()).containsOnlyKeys("registration_id");
    }
}
