package net.bombonato.olympus.auth.api;

import java.util.UUID;

/**
 * A tenant the caller may switch to ({@code GET /me/tenants}). Only effectively active tenants are listed, in tree
 * order; {@code depth} is the distance from the top master (0 = no master) and drives the indentation.
 */
public record AccessibleTenant(
        UUID id,
        String key,
        String name,
        String appName,
        String paletteId,
        String iconId,
        UUID parentTenantId,
        int depth,
        boolean home,
        boolean current) {
}
