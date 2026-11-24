package net.bombonato.olympus.auth.domain;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "app_user")
public class AppUser extends AuditedEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @Column(nullable = false, length = 100)
    private String username;

    @Column(nullable = false, length = 320)
    private String email;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 40)
    private String mobile;

    @Column(nullable = false, length = 100)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private RecordStatus status = RecordStatus.ACTIVE;

    /** Column is not "system_user": that is a reserved SQL function name in PostgreSQL 16+. */
    @Column(name = "system_account", nullable = false)
    private boolean systemUser;

    @Column(nullable = false, length = 16)
    private String locale = "en";

    private UUID avatarFileId;

    @Column(nullable = false)
    private long signInCount;

    private Instant currentSignInAt;

    @Column(length = 64)
    private String currentSignInIp;

    private Instant lastSignInAt;

    @Column(length = 64)
    private String lastSignInIp;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "user_permission", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "permission", nullable = false, length = 128)
    private Set<String> permissions = new HashSet<>();

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "user_group",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "group_id"))
    private Set<PermissionGroup> groups = new HashSet<>();

    /** Tenants the user may enter directly (descendants are inherited). Always contains the home {@link #tenant}. */
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "user_tenant",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "tenant_id"))
    private Set<Tenant> authorizedTenants = new HashSet<>();

    public Tenant getTenant() {
        return tenant;
    }

    public void setTenant(Tenant tenant) {
        this.tenant = tenant;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getMobile() {
        return mobile;
    }

    public void setMobile(String mobile) {
        this.mobile = mobile;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public RecordStatus getStatus() {
        return status;
    }

    public void setStatus(RecordStatus status) {
        this.status = status;
    }

    public boolean isSystemUser() {
        return systemUser;
    }

    public void setSystemUser(boolean systemUser) {
        this.systemUser = systemUser;
    }

    public String getLocale() {
        return locale;
    }

    public void setLocale(String locale) {
        this.locale = locale;
    }

    public UUID getAvatarFileId() {
        return avatarFileId;
    }

    public void setAvatarFileId(UUID avatarFileId) {
        this.avatarFileId = avatarFileId;
    }

    public long getSignInCount() {
        return signInCount;
    }

    public void setSignInCount(long signInCount) {
        this.signInCount = signInCount;
    }

    public Instant getCurrentSignInAt() {
        return currentSignInAt;
    }

    public void setCurrentSignInAt(Instant currentSignInAt) {
        this.currentSignInAt = currentSignInAt;
    }

    public String getCurrentSignInIp() {
        return currentSignInIp;
    }

    public void setCurrentSignInIp(String currentSignInIp) {
        this.currentSignInIp = currentSignInIp;
    }

    public Instant getLastSignInAt() {
        return lastSignInAt;
    }

    public void setLastSignInAt(Instant lastSignInAt) {
        this.lastSignInAt = lastSignInAt;
    }

    public String getLastSignInIp() {
        return lastSignInIp;
    }

    public void setLastSignInIp(String lastSignInIp) {
        this.lastSignInIp = lastSignInIp;
    }

    public Set<String> getPermissions() {
        return permissions;
    }

    public void setPermissions(Set<String> permissions) {
        this.permissions = permissions == null ? new HashSet<>() : permissions;
    }

    public Set<PermissionGroup> getGroups() {
        return groups;
    }

    public void setGroups(Set<PermissionGroup> groups) {
        this.groups = groups == null ? new HashSet<>() : groups;
    }

    public Set<Tenant> getAuthorizedTenants() {
        return authorizedTenants;
    }

    public void setAuthorizedTenants(Set<Tenant> authorizedTenants) {
        this.authorizedTenants = authorizedTenants == null ? new HashSet<>() : authorizedTenants;
    }
}
