package net.bombonato.olympus.sdk.tenant;

import java.util.UUID;

/**
 * A row of another tenant was about to be read, changed or removed. Rendered as {@code 404} so callers cannot
 * probe for ids of other tenants.
 */
public class CrossTenantAccessException extends RuntimeException {

    public CrossTenantAccessException(String entity, UUID rowTenant, UUID currentTenant) {
        super("Cross-tenant access to " + entity + " blocked (row tenant " + rowTenant + ", current tenant "
                + currentTenant + ")");
    }
}
