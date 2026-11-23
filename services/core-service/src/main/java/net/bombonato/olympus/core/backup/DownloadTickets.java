package net.bombonato.olympus.core.backup;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single-use, short-lived download tickets. The browser cannot attach the bearer token to a plain navigation, so
 * an authorized user first asks for a ticket and then downloads natively (streaming, no blob in memory) with it.
 */
public class DownloadTickets {

    private static final SecureRandom RANDOM = new SecureRandom();
    static final int MAX_OPEN = 1_000;

    /** Who asked for a ticket, for the audit trail of the download. */
    public record Ticket(String backupId, BackupService.Actor actor, Instant expiresAt) {
    }

    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    public DownloadTickets(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    /** A freshly issued ticket. */
    public record Issued(String token, Instant expiresAt) {
    }

    public Issued issue(String backupId, BackupService.Actor actor) {
        purgeExpired();
        if (tickets.size() >= MAX_OPEN) {
            throw new IllegalStateException("Too many open download tickets");
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = clock.instant().plus(ttl);
        tickets.put(token, new Ticket(backupId, actor, expiresAt));
        return new Issued(token, expiresAt);
    }

    /** Redeems a ticket once; empty when unknown, expired or issued for another backup. */
    public Optional<Ticket> consume(String token, String backupId) {
        if (token == null || token.isEmpty()) {
            return Optional.empty();
        }
        Ticket ticket = tickets.remove(token);
        if (ticket == null || ticket.expiresAt().isBefore(clock.instant())
                || !MessageDigest.isEqual(ticket.backupId().getBytes(StandardCharsets.UTF_8),
                        String.valueOf(backupId).getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        return Optional.of(ticket);
    }

    void purgeExpired() {
        Instant now = clock.instant();
        tickets.values().removeIf(ticket -> ticket.expiresAt().isBefore(now));
    }
}
