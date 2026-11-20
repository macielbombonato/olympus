package net.bombonato.olympus.auth.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import net.bombonato.olympus.auth.security.LoginAttemptLimiter;

/** {@code olympus.security.login.*} — brute-force guard for {@code POST /auth/login}. */
@ConfigurationProperties(prefix = "olympus.security.login")
public class LoginSecurityProperties {

    private int maxAttempts = LoginAttemptLimiter.DEFAULT_MAX_ATTEMPTS;
    private Duration window = LoginAttemptLimiter.DEFAULT_WINDOW;
    private int maxKeys = LoginAttemptLimiter.DEFAULT_MAX_KEYS;

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public Duration getWindow() {
        return window;
    }

    public void setWindow(Duration window) {
        this.window = window;
    }

    public int getMaxKeys() {
        return maxKeys;
    }

    public void setMaxKeys(int maxKeys) {
        this.maxKeys = maxKeys;
    }
}
