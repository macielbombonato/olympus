package net.bombonato.olympus.sdk.autoconfigure;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code olympus.module.*} — how the module reaches the platform and how it tells admins to register it. */
@ConfigurationProperties(prefix = "olympus.module")
public class OlympusModuleProperties {

    /** JWKS of auth-service (internal Docker URL). */
    private String jwksUri = "http://auth-service:8081/.well-known/jwks.json";

    /** Expected {@code iss} of access tokens. */
    private String issuer = "olympus";

    /** Expected {@code aud} of access tokens. */
    private String audience = "olympus";

    /** auth-service base URL used by {@code PlatformClient} (internal Docker URL, never the public one). */
    private String platformUrl = "http://auth-service:8081";

    /** How long platform answers (tenant, profile) are cached per token. */
    private Duration platformCacheTtl = Duration.ofSeconds(30);

    /** Connect/read timeout of platform calls. */
    private Duration platformTimeout = Duration.ofSeconds(3);

    /**
     * Base URL to register in Olympus (what registry and gateway call), e.g. {@code http://billing-module:8091}.
     * Defaults to {@code http://<spring.application.name or HOSTNAME>:<server port>}.
     */
    private String publicBaseUrl;

    public String getJwksUri() {
        return jwksUri;
    }

    public void setJwksUri(String jwksUri) {
        this.jwksUri = jwksUri;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = audience;
    }

    public String getPlatformUrl() {
        return platformUrl;
    }

    public void setPlatformUrl(String platformUrl) {
        this.platformUrl = platformUrl;
    }

    public Duration getPlatformCacheTtl() {
        return platformCacheTtl;
    }

    public void setPlatformCacheTtl(Duration platformCacheTtl) {
        this.platformCacheTtl = platformCacheTtl;
    }

    public Duration getPlatformTimeout() {
        return platformTimeout;
    }

    public void setPlatformTimeout(Duration platformTimeout) {
        this.platformTimeout = platformTimeout;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }
}
