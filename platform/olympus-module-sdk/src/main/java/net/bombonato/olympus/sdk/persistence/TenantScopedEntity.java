package net.bombonato.olympus.sdk.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.annotations.TenantId;

/**
 * Base class of every module entity that holds business data (enforced at startup).
 *
 * <ul>
 *   <li>{@code tenant_id} is Hibernate's {@link TenantId} discriminator: every query, load by id, update and delete
 *       of a subclass gets {@code tenant_id = <current tenant>} automatically, so a repository cannot read or touch
 *       another tenant's rows, not even by id.</li>
 *   <li>{@link TenantScopeListener} stamps the tenant and audit columns on insert, and refuses to load, update or
 *       delete a row of another tenant (defence in depth, e.g. against native queries).</li>
 * </ul>
 *
 * Columns the table must have (see the example migration): {@code tenant_id uuid not null}, {@code created_at},
 * {@code created_by}, {@code created_by_name}, {@code updated_at}, {@code updated_by}, plus an index starting with
 * {@code tenant_id}.
 */
@MappedSuperclass
@EntityListeners(TenantScopeListener.class)
public abstract class TenantScopedEntity implements TenantOwned {

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "created_by_name", length = 200, updatable = false)
    private String createdByName;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Override
    public UUID getTenantId() {
        return tenantId;
    }

    @Override
    public void setTenantId(UUID tenantId) {
        this.tenantId = tenantId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /** User id of the creator; {@code null} when created by background work ({@code TenantContext.callAs}). */
    public UUID getCreatedBy() {
        return createdBy;
    }

    public String getCreatedByName() {
        return createdByName;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    void stampCreated(Instant now, UUID userId, String userName) {
        this.createdAt = now;
        this.createdBy = userId;
        this.createdByName = userName;
        stampUpdated(now, userId);
    }

    void stampUpdated(Instant now, UUID userId) {
        this.updatedAt = now;
        this.updatedBy = userId;
    }
}
