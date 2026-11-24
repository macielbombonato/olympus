package net.bombonato.olympus.auth.domain;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Table(name = "tenant")
public class Tenant extends AuditedEntity {

    @Column(name = "key", nullable = false, length = 64)
    private String key;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "app_name", nullable = false, length = 40)
    private String appName = TenantBranding.DEFAULT_APP_NAME;

    @Column(name = "palette_id", nullable = false, length = 32)
    private String paletteId = TenantBranding.DEFAULT_PALETTE_ID;

    @Column(name = "icon_id", nullable = false, length = 32)
    private String iconId = TenantBranding.DEFAULT_ICON_ID;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RecordStatus status = RecordStatus.ACTIVE;

    @Column(nullable = false)
    private boolean showAds;

    @Column(length = 200)
    private String adClient;

    @Column(length = 200)
    private String adSlot;

    @Column(length = 200)
    private String analyticsId;

    @Column(nullable = false)
    private boolean sendAuthEmail;

    @Column(nullable = false)
    private boolean emailUseTenantConfig;

    @Column(length = 320)
    private String emailFrom;

    @Column(length = 255)
    private String smtpHost;

    private Integer smtpPort;

    @Column(length = 255)
    private String smtpUsername;

    @Column(columnDefinition = "text")
    private String smtpPasswordEnc;

    @Column(nullable = false)
    private boolean smtpTls = true;

    /** Master tenant (optional). Its own status is never changed by the master's; see {@code TenantHierarchy}. */
    @Column(name = "parent_tenant_id")
    private UUID parentTenantId;

    public UUID getParentTenantId() {
        return parentTenantId;
    }

    public void setParentTenantId(UUID parentTenantId) {
        this.parentTenantId = parentTenantId;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public String getPaletteId() {
        return paletteId;
    }

    public void setPaletteId(String paletteId) {
        this.paletteId = paletteId;
    }

    public String getIconId() {
        return iconId;
    }

    public void setIconId(String iconId) {
        this.iconId = iconId;
    }

    public RecordStatus getStatus() {
        return status;
    }

    public void setStatus(RecordStatus status) {
        this.status = status;
    }

    public boolean isShowAds() {
        return showAds;
    }

    public void setShowAds(boolean showAds) {
        this.showAds = showAds;
    }

    public String getAdClient() {
        return adClient;
    }

    public void setAdClient(String adClient) {
        this.adClient = adClient;
    }

    public String getAdSlot() {
        return adSlot;
    }

    public void setAdSlot(String adSlot) {
        this.adSlot = adSlot;
    }

    public String getAnalyticsId() {
        return analyticsId;
    }

    public void setAnalyticsId(String analyticsId) {
        this.analyticsId = analyticsId;
    }

    public boolean isSendAuthEmail() {
        return sendAuthEmail;
    }

    public void setSendAuthEmail(boolean sendAuthEmail) {
        this.sendAuthEmail = sendAuthEmail;
    }

    public boolean isEmailUseTenantConfig() {
        return emailUseTenantConfig;
    }

    public void setEmailUseTenantConfig(boolean emailUseTenantConfig) {
        this.emailUseTenantConfig = emailUseTenantConfig;
    }

    public String getEmailFrom() {
        return emailFrom;
    }

    public void setEmailFrom(String emailFrom) {
        this.emailFrom = emailFrom;
    }

    public String getSmtpHost() {
        return smtpHost;
    }

    public void setSmtpHost(String smtpHost) {
        this.smtpHost = smtpHost;
    }

    public Integer getSmtpPort() {
        return smtpPort;
    }

    public void setSmtpPort(Integer smtpPort) {
        this.smtpPort = smtpPort;
    }

    public String getSmtpUsername() {
        return smtpUsername;
    }

    public void setSmtpUsername(String smtpUsername) {
        this.smtpUsername = smtpUsername;
    }

    public String getSmtpPasswordEnc() {
        return smtpPasswordEnc;
    }

    public void setSmtpPasswordEnc(String smtpPasswordEnc) {
        this.smtpPasswordEnc = smtpPasswordEnc;
    }

    public boolean isSmtpTls() {
        return smtpTls;
    }

    public void setSmtpTls(boolean smtpTls) {
        this.smtpTls = smtpTls;
    }
}
