package net.bombonato.olympus.auth.domain;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * An OIDC identity provider. {@code global} providers ({@code tenantId == null}) are offered on every tenant; the
 * others only to users who may enter {@code tenantId}. The client secret is stored encrypted ({@code CryptoService}).
 */
@Entity
@Table(name = "sso_provider")
public class SsoProvider extends AuditedEntity {

    @Column(name = "key", nullable = false, length = 64)
    private String key;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SsoProviderType type = SsoProviderType.OIDC;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Column(name = "issuer_uri", nullable = false, length = 500)
    private String issuerUri;

    @Column(name = "client_id", nullable = false, length = 255)
    private String clientId;

    @Column(name = "client_secret_enc", columnDefinition = "text")
    private String clientSecretEnc;

    @Column(nullable = false, length = 500)
    private String scopes = "openid email profile";

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "global", nullable = false)
    private boolean global;

    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "allowed_hosted_domain", length = 255)
    private String allowedHostedDomain;

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public SsoProviderType getType() {
        return type;
    }

    public void setType(SsoProviderType type) {
        this.type = type;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getIssuerUri() {
        return issuerUri;
    }

    public void setIssuerUri(String issuerUri) {
        this.issuerUri = issuerUri;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientSecretEnc() {
        return clientSecretEnc;
    }

    public void setClientSecretEnc(String clientSecretEnc) {
        this.clientSecretEnc = clientSecretEnc;
    }

    public String getScopes() {
        return scopes;
    }

    public void setScopes(String scopes) {
        this.scopes = scopes;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isGlobal() {
        return global;
    }

    public void setGlobal(boolean global) {
        this.global = global;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public void setTenantId(UUID tenantId) {
        this.tenantId = tenantId;
    }

    public String getAllowedHostedDomain() {
        return allowedHostedDomain;
    }

    public void setAllowedHostedDomain(String allowedHostedDomain) {
        this.allowedHostedDomain = allowedHostedDomain;
    }
}
