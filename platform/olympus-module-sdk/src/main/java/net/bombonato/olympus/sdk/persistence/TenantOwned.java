package net.bombonato.olympus.sdk.persistence;

import java.util.UUID;

/** A row that belongs to exactly one tenant. Implemented by {@link TenantScopedEntity}; do not set it by hand. */
public interface TenantOwned {

    UUID getTenantId();

    void setTenantId(UUID tenantId);
}
