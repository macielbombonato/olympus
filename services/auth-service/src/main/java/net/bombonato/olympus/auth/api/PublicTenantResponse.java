package net.bombonato.olympus.auth.api;

/** Public (pre-login) tenant branding: application name, palette id and icon id. */
public record PublicTenantResponse(String appName, String paletteId, String iconId) {
}
