package net.bombonato.olympus.auth.api;

/** Public (pre-login) tenant branding: only the application name and the palette id. */
public record PublicTenantResponse(String appName, String paletteId) {
}
