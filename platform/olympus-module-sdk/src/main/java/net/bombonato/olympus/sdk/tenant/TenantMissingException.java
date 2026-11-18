package net.bombonato.olympus.sdk.tenant;

/** Tenant-scoped data was touched without a tenant in {@link TenantContext}. */
public class TenantMissingException extends IllegalStateException {

    public TenantMissingException() {
        super("No tenant in context: tenant-scoped data needs an authenticated request or TenantContext.callAs");
    }
}
