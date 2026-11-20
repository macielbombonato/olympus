package net.bombonato.olympus.auth.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;

import net.bombonato.olympus.auth.support.Texts;

/**
 * In-memory sliding-window guard for failed logins, keyed by normalized username and client IP.
 * The map is capped so a flood of distinct keys cannot grow without bound.
 */
public final class LoginAttemptLimiter {

    public static final int DEFAULT_MAX_ATTEMPTS = 10;
    public static final Duration DEFAULT_WINDOW = Duration.ofMinutes(5);
    public static final int DEFAULT_MAX_KEYS = 10_000;

    private final int maxAttempts;
    private final Duration window;
    private final int maxKeys;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public LoginAttemptLimiter(int maxAttempts, Duration window) {
        this(maxAttempts, window, DEFAULT_MAX_KEYS, Clock.systemUTC());
    }

    public LoginAttemptLimiter(int maxAttempts, Duration window, int maxKeys, Clock clock) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
        if (maxKeys < 1) {
            throw new IllegalArgumentException("maxKeys must be at least 1");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock is required");
        }
        this.maxAttempts = maxAttempts;
        this.window = window;
        this.maxKeys = maxKeys;
        this.clock = clock;
    }

    /** Rejects the attempt when this key already has {@code maxAttempts} failures inside the window. */
    public void checkAllowed(String username, String clientIp) {
        String key = key(username, clientIp);
        Deque<Instant> hits = attempts.get(key);
        if (hits == null) {
            return;
        }
        Instant now = clock.instant();
        synchronized (hits) {
            dropExpired(hits, now);
            if (hits.isEmpty()) {
                attempts.remove(key, hits);
                return;
            }
            if (hits.size() >= maxAttempts) {
                Instant oldest = hits.peekFirst();
                long retryAfter = Math.max(1, Duration.between(now, oldest.plus(window)).getSeconds());
                throw new LoginRateLimitedException(retryAfter);
            }
        }
    }

    public void recordFailure(String username, String clientIp) {
        String key = key(username, clientIp);
        Instant now = clock.instant();
        Deque<Instant> hits = attempts.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (hits) {
            dropExpired(hits, now);
            hits.addLast(now);
        }
        pruneOverflow();
    }

    /** Successful authentication clears the counter for this username and address. */
    public void reset(String username, String clientIp) {
        attempts.remove(key(username, clientIp));
    }

    public int trackedKeys() {
        return attempts.size();
    }

    private void pruneOverflow() {
        if (attempts.size() <= maxKeys) {
            return;
        }
        Instant now = clock.instant();
        attempts.entrySet().removeIf(entry -> {
            Deque<Instant> hits = entry.getValue();
            synchronized (hits) {
                dropExpired(hits, now);
                return hits.isEmpty();
            }
        });
        Iterator<String> keys = attempts.keySet().iterator();
        while (attempts.size() > maxKeys && keys.hasNext()) {
            keys.next();
            keys.remove();
        }
    }

    private void dropExpired(Deque<Instant> hits, Instant now) {
        Instant cutoff = now.minus(window);
        while (!hits.isEmpty() && !hits.peekFirst().isAfter(cutoff)) {
            hits.removeFirst();
        }
    }

    static String key(String username, String clientIp) {
        String user = Texts.lower(username);
        String ip = clientIp == null ? "" : clientIp.trim();
        return (user == null ? "-" : user) + "|" + (ip.isEmpty() ? "-" : ip);
    }
}
