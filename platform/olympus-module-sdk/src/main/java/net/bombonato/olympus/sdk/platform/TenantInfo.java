package net.bombonato.olympus.sdk.platform;

import java.util.UUID;

/** The caller's tenant as known by auth-service, with its branding (application name and palette id). */
public record TenantInfo(UUID id, String key, String name, String appName, String paletteId) {
}
