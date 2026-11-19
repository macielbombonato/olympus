package net.bombonato.olympus.auth.api;

public record MeTenant(
        java.util.UUID id,
        String key,
        String name,
        String appName,
        String paletteId,
        boolean showAds,
        String adClient,
        String adSlot,
        String analyticsId) {
}
