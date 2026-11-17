package net.bombonato.olympus.gateway.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Gateway settings ({@code olympus.*}). */
@ConfigurationProperties(prefix = "olympus")
public class OlympusGatewayProperties {

    private String authUrl = "http://localhost:8081";
    private String registryUrl = "http://localhost:8082";
    private String coreUrl = "http://localhost:8083";

    /** Shared secret sent to the registry and required on {@code /gateway/**}. */
    private String internalKey = "";

    private String jwksUri = "http://localhost:8081/.well-known/jwks.json";
    private String issuer = "olympus";

    /** Poll interval for dynamic module routes. */
    private Duration routesRefresh = Duration.ofSeconds(10);

    public String getAuthUrl() {
        return authUrl;
    }

    public void setAuthUrl(String authUrl) {
        this.authUrl = authUrl;
    }

    public String getRegistryUrl() {
        return registryUrl;
    }

    public void setRegistryUrl(String registryUrl) {
        this.registryUrl = registryUrl;
    }

    public String getCoreUrl() {
        return coreUrl;
    }

    public void setCoreUrl(String coreUrl) {
        this.coreUrl = coreUrl;
    }

    public String getInternalKey() {
        return internalKey;
    }

    public void setInternalKey(String internalKey) {
        this.internalKey = internalKey;
    }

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

    public Duration getRoutesRefresh() {
        return routesRefresh;
    }

    public void setRoutesRefresh(Duration routesRefresh) {
        this.routesRefresh = routesRefresh;
    }
}
