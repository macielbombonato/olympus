package net.bombonato.olympus.auth.api;

public record MeTenant(
        java.util.UUID id,
        String key,
        String name,
        String theme,
        boolean showAds,
        String adClient,
        String adSlot,
        String analyticsId) {
}
