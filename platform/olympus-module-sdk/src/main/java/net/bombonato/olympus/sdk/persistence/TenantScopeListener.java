package net.bombonato.olympus.sdk.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.PostLoad;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;

import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.tenant.CrossTenantAccessException;
import net.bombonato.olympus.sdk.tenant.TenantContext;

/** JPA callbacks of {@link TenantScopedEntity}: stamp on insert, refuse any cross-tenant load/update/delete. */
public class TenantScopeListener {

    @PrePersist
    void beforeInsert(Object entity) {
        UUID current = TenantContext.requireTenantId();
        TenantOwned owned = (TenantOwned) entity;
        if (owned.getTenantId() != null && !owned.getTenantId().equals(current)) {
            throw new CrossTenantAccessException(name(entity), owned.getTenantId(), current);
        }
        owned.setTenantId(current);
        if (entity instanceof TenantScopedEntity scoped) {
            OlympusPrincipal user = TenantContext.currentPrincipal().orElse(null);
            scoped.stampCreated(Instant.now(), user == null ? null : user.userId(),
                    user == null ? null : user.username());
        }
    }

    @PreUpdate
    void beforeUpdate(Object entity) {
        verify(entity);
        if (entity instanceof TenantScopedEntity scoped) {
            scoped.stampUpdated(Instant.now(), TenantContext.currentPrincipal().map(OlympusPrincipal::userId).orElse(null));
        }
    }

    @PreRemove
    void beforeDelete(Object entity) {
        verify(entity);
    }

    @PostLoad
    void afterLoad(Object entity) {
        verify(entity);
    }

    private static void verify(Object entity) {
        UUID current = TenantContext.requireTenantId();
        UUID row = ((TenantOwned) entity).getTenantId();
        if (!current.equals(row)) {
            throw new CrossTenantAccessException(name(entity), row, current);
        }
    }

    private static String name(Object entity) {
        return entity.getClass().getSimpleName();
    }
}
