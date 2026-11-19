package net.bombonato.olympus.sdk.platform;

/**
 * Platform data a module needs about the current request, fetched on behalf of the caller (their bearer token is
 * forwarded to auth-service, so the platform applies its own rules) and cached briefly per token.
 *
 * <p>It only ever returns the caller's own tenant and profile; there is deliberately no way to list or read other
 * tenants from a module.
 */
public interface PlatformClient {

    /** Tenant the caller is signed into (id, key, name, appName, paletteId). */
    TenantInfo currentTenant();

    /** Profile of the caller (name, email, locale, groups, permissions…). */
    UserProfile currentUser();
}
