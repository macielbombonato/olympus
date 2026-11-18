package net.bombonato.olympus.common.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Shared {@code olympus.*} settings used by every backend service. */
@ConfigurationProperties(prefix = "olympus")
public class OlympusProperties {

    /** Expected issuer of access tokens. */
    private String issuer = "olympus";

    /** JWKS endpoint of the auth service. */
    private String jwksUri = "http://localhost:8081/.well-known/jwks.json";

    /** Shared secret for service-to-service calls on /internal/**. */
    private String internalKey = "";

    /** Base URL of core-service (audit trail). */
    private String coreUrl = "http://localhost:8083";

    /** Name of this service, recorded in audit events. */
    private String serviceName = "unknown";

    /** Extra paths that do not require authentication (Ant patterns). */
    private List<String> publicPaths = new ArrayList<>();

    /** Paths whose GET requests (only GET) do not require authentication (Ant patterns). */
    private List<String> publicGetPaths = new ArrayList<>();

    private boolean auditEnabled = true;

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public String getJwksUri() {
        return jwksUri;
    }

    public void setJwksUri(String jwksUri) {
        this.jwksUri = jwksUri;
    }

    public String getInternalKey() {
        return internalKey;
    }

    public void setInternalKey(String internalKey) {
        this.internalKey = internalKey;
    }

    public String getCoreUrl() {
        return coreUrl;
    }

    public void setCoreUrl(String coreUrl) {
        this.coreUrl = coreUrl;
    }

    public String getServiceName() {
        return serviceName;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public List<String> getPublicGetPaths() {
        return publicGetPaths;
    }

    public void setPublicGetPaths(List<String> publicGetPaths) {
        this.publicGetPaths = publicGetPaths;
    }

    public List<String> getPublicPaths() {
        return publicPaths;
    }

    public void setPublicPaths(List<String> publicPaths) {
        this.publicPaths = publicPaths;
    }

    public boolean isAuditEnabled() {
        return auditEnabled;
    }

    public void setAuditEnabled(boolean auditEnabled) {
        this.auditEnabled = auditEnabled;
    }
}
