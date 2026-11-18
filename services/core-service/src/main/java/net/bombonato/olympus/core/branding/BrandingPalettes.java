package net.bombonato.olympus.core.branding;

import java.util.Set;

/** Palette ids the UI knows how to render. The colours themselves live in the frontend. */
public final class BrandingPalettes {

    public static final Set<String> IDS = Set.of("olympus", "forest", "sunset", "slate");

    private BrandingPalettes() {
    }

    public static boolean isValid(String id) {
        return id != null && IDS.contains(id);
    }
}
