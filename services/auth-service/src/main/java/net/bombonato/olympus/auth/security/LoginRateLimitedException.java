package net.bombonato.olympus.auth.security;

/**
 * Too many failed logins for one username and client address. Not an {@code ApiException}, so the
 * login controller does not count the rejection itself as another failure.
 */
public class LoginRateLimitedException extends RuntimeException {

    private final long retryAfterSeconds;

    public LoginRateLimitedException(long retryAfterSeconds) {
        super("Too many failed login attempts");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
