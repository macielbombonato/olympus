package net.bombonato.olympus.auth.domain;

import java.util.Set;

/** Tenant branding rules. Palette ids must match the palettes the frontend renders ({@code branding/palettes.ts}). */
public final class TenantBranding {

    public static final String DEFAULT_APP_NAME = "Olympus";
    public static final String DEFAULT_PALETTE_ID = "olympus";
    public static final int MAX_APP_NAME_LENGTH = 40;
    public static final Set<String> PALETTE_IDS = Set.of("olympus", "forest", "sunset", "slate");

    private TenantBranding() {
    }

    public static boolean isPalette(String id) {
        return id != null && PALETTE_IDS.contains(id);
    }

    /** Trimmed, valid application name, or {@code null} when it is blank, too long or has control characters. */
    public static String cleanAppName(String value) {
        if (value == null) {
            return null;
        }
        String name = value.trim();
        if (name.isEmpty() || name.length() > MAX_APP_NAME_LENGTH || name.chars().anyMatch(Character::isISOControl)) {
            return null;
        }
        return name;
    }
}
