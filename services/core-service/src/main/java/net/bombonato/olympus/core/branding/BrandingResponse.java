package net.bombonato.olympus.core.branding;

/** Only what the shell needs before login: the display name and the palette id. */
public record BrandingResponse(String appName, String paletteId) {

    public static final String DEFAULT_APP_NAME = "Olympus";
    public static final String DEFAULT_PALETTE_ID = "olympus";

    public static BrandingResponse defaults() {
        return new BrandingResponse(DEFAULT_APP_NAME, DEFAULT_PALETTE_ID);
    }

    static BrandingResponse from(BrandingEntity row) {
        return new BrandingResponse(row.getAppName(), row.getPaletteId());
    }
}
