package net.bombonato.olympus.registry.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A registered pluggable module (table {@code module}). */
@Entity
@Table(name = "module")
public class ModuleEntity {

    public static final String DEFAULT_HEALTH_PATH = "/actuator/health";

    @Id
    private UUID id;

    @Column(name = "key", nullable = false, unique = true, length = 40)
    private String moduleKey;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 2000)
    private String description;

    @Column(length = 50)
    private String version;

    @Column(name = "base_url", nullable = false, length = 500)
    private String baseUrl;

    @Column(name = "route_prefix", nullable = false, unique = true, length = 40)
    private String routePrefix;

    @Column(name = "health_path", nullable = false, length = 500)
    private String healthPath = DEFAULT_HEALTH_PATH;

    @Column(name = "ui_url", length = 1000)
    private String uiUrl;

    @Column(length = 100)
    private String icon;

    @Column(nullable = false)
    private boolean enabled;

    @Enumerated(EnumType.STRING)
    @Column(name = "health_status", nullable = false, length = 20)
    private HealthStatus healthStatus = HealthStatus.UNKNOWN;

    @Column(name = "last_health_check_at")
    private Instant lastHealthCheckAt;

    @Column(name = "last_health_error", length = 2000)
    private String lastHealthError;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "menu_items", nullable = false, columnDefinition = "jsonb")
    private List<MenuItem> menuItems = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "public_paths", nullable = false, columnDefinition = "jsonb")
    private List<String> publicPaths = new ArrayList<>();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "i18n", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> i18n = new LinkedHashMap<>();

    @OneToMany(mappedBy = "module", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("permissionKey ASC")
    private List<ModulePermissionEntity> permissions = new ArrayList<>();

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "updated_by", length = 100)
    private String updatedBy;

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }

    /** Whether the module declares at least one permission. */
    public boolean hasPermissions() {
        return !permissions.isEmpty();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getKey() {
        return moduleKey;
    }

    public void setKey(String key) {
        this.moduleKey = key;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getRoutePrefix() {
        return routePrefix;
    }

    public void setRoutePrefix(String routePrefix) {
        this.routePrefix = routePrefix;
    }

    public String getHealthPath() {
        return healthPath;
    }

    public void setHealthPath(String healthPath) {
        this.healthPath = healthPath;
    }

    public String getUiUrl() {
        return uiUrl;
    }

    public void setUiUrl(String uiUrl) {
        this.uiUrl = uiUrl;
    }

    public String getIcon() {
        return icon;
    }

    public void setIcon(String icon) {
        this.icon = icon;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public HealthStatus getHealthStatus() {
        return healthStatus;
    }

    public void setHealthStatus(HealthStatus healthStatus) {
        this.healthStatus = healthStatus;
    }

    public Instant getLastHealthCheckAt() {
        return lastHealthCheckAt;
    }

    public void setLastHealthCheckAt(Instant lastHealthCheckAt) {
        this.lastHealthCheckAt = lastHealthCheckAt;
    }

    public String getLastHealthError() {
        return lastHealthError;
    }

    public void setLastHealthError(String lastHealthError) {
        this.lastHealthError = lastHealthError;
    }

    public List<MenuItem> getMenuItems() {
        return menuItems;
    }

    public void setMenuItems(List<MenuItem> menuItems) {
        this.menuItems = menuItems;
    }

    public List<String> getPublicPaths() {
        return publicPaths;
    }

    public void setPublicPaths(List<String> publicPaths) {
        this.publicPaths = publicPaths;
    }

    public Map<String, Object> getI18n() {
        return i18n;
    }

    public void setI18n(Map<String, Object> i18n) {
        this.i18n = i18n;
    }

    public List<ModulePermissionEntity> getPermissions() {
        return permissions;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }
}
