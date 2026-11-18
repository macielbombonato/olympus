package net.bombonato.olympus.sdk.persistence;

import java.util.UUID;

import org.hibernate.context.spi.CurrentTenantIdentifierResolver;

import net.bombonato.olympus.sdk.tenant.TenantContext;

/**
 * Feeds Hibernate's {@code @TenantId} discriminator from {@link TenantContext}. Without a tenant it returns
 * {@link #NO_TENANT}, an id no row has, so nothing is visible. No tenant is ever a Hibernate "root" tenant (which
 * would disable the filter): Olympus root users are still limited to the tenant they are signed into.
 */
public class OlympusTenantIdentifierResolver implements CurrentTenantIdentifierResolver<UUID> {

    public static final UUID NO_TENANT = new UUID(0L, 0L);

    @Override
    public UUID resolveCurrentTenantIdentifier() {
        return TenantContext.currentTenantId().orElse(NO_TENANT);
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return false;
    }

    @Override
    public boolean isRoot(UUID tenantId) {
        return false;
    }
}
