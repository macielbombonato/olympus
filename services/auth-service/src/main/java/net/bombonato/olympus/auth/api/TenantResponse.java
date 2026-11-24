package net.bombonato.olympus.auth.api;

import java.time.Instant;
import java.util.UUID;

public record TenantResponse(
        UUID id,
        String key,
        String name,
        String appName,
        String paletteId,
        String iconId,
        String status,
        boolean showAds,
        String adClient,
        String adSlot,
        String analyticsId,
        boolean sendAuthEmail,
        boolean emailUseTenantConfig,
        String emailFrom,
        String smtpHost,
        Integer smtpPort,
        String smtpUsername,
        boolean smtpPasswordSet,
        boolean smtpTls,
        long userCount,
        Instant createdAt,
        Instant updatedAt,
        /** {@code LOCKED} when the tenant or any of its masters is locked. */
        String effectiveStatus,
        UUID parentTenantId,
        String parentTenantName,
        /** Nearest locked master that blocks this tenant, or null. */
        String blockedByTenantName,
        int depth,
        int childCount,
        boolean defaultTenant) {
}
