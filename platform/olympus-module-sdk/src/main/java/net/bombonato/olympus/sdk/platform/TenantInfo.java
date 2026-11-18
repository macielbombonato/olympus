package net.bombonato.olympus.sdk.platform;

import java.util.UUID;

/** The caller's tenant as known by auth-service ({@code theme} is the tenant's colour/branding key). */
public record TenantInfo(UUID id, String key, String name, String theme) {
}
