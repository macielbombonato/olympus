package net.bombonato.olympus.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Edge security headers ({@code olympus.security.*}). HSTS stays off by default so local HTTP
 * development is not pinned; production turns it on in {@code application-prod.yml}.
 */
@ConfigurationProperties(prefix = "olympus.security")
public class OlympusSecurityProperties {

    /** When true, responses get {@code Strict-Transport-Security} unless the downstream already set it. */
    private boolean hstsEnabled = false;

    public boolean isHstsEnabled() {
        return hstsEnabled;
    }

    public void setHstsEnabled(boolean hstsEnabled) {
        this.hstsEnabled = hstsEnabled;
    }
}
