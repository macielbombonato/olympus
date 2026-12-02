package net.bombonato.olympus.auth.sso;

import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.support.Texts;

/**
 * Encrypts the two short-lived SSO cookies with {@code OLYMPUS_ENCRYPTION_KEY} (AES-256-GCM, so a tampered value fails
 * to decrypt). Values are base64url so they are valid cookie octets.
 */
@Component
public class SsoCookieCodec {

    public static final String PENDING_COOKIE = "OLYMPUS_SSO_FLOW";
    public static final String TICKET_COOKIE = "OLYMPUS_SSO_SESSION";
    public static final Duration PENDING_TTL = Duration.ofMinutes(10);
    public static final Duration TICKET_TTL = Duration.ofMinutes(2);

    private final CryptoService crypto;
    private final ObjectMapper json;
    private final Clock clock;

    @Autowired
    public SsoCookieCodec(CryptoService crypto, ObjectMapper json) {
        this(crypto, json, Clock.systemUTC());
    }

    SsoCookieCodec(CryptoService crypto, ObjectMapper json, Clock clock) {
        this.crypto = crypto;
        this.json = json;
        this.clock = clock;
    }

    public long pendingExpiry() {
        return clock.instant().plus(PENDING_TTL).getEpochSecond();
    }

    public String encodePending(PendingLogin pending) {
        return seal(pending);
    }

    /** Empty when missing, tampered, encrypted with another key, or expired. */
    public Optional<PendingLogin> decodePending(String cookie) {
        return open(cookie, PendingLogin.class).filter(p -> p.expiresAtEpochSecond() > clock.instant().getEpochSecond());
    }

    public String encodeTicket(String refreshToken) {
        return seal(new Ticket(refreshToken, clock.instant().plus(TICKET_TTL).getEpochSecond()));
    }

    /** The refresh token carried by a still-valid ticket. */
    public Optional<String> decodeTicket(String cookie) {
        return open(cookie, Ticket.class)
                .filter(t -> t.expiresAtEpochSecond() > clock.instant().getEpochSecond())
                .map(Ticket::refreshToken)
                .filter(token -> !Texts.blank(token));
    }

    private String seal(Object value) {
        try {
            String sealed = crypto.encrypt(json.writeValueAsString(value));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(Base64.getDecoder().decode(sealed));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize SSO cookie", ex);
        }
    }

    private <T> Optional<T> open(String cookie, Class<T> type) {
        if (Texts.blank(cookie)) {
            return Optional.empty();
        }
        try {
            String standard = Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(cookie.trim()));
            return Optional.ofNullable(json.readValue(crypto.decrypt(standard), type));
        } catch (JsonProcessingException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public record Ticket(String refreshToken, long expiresAtEpochSecond) {
    }
}
