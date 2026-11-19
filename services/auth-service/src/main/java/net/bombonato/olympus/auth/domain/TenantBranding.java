package net.bombonato.olympus.auth.domain;

import java.util.Locale;
import java.util.Set;

/**
 * Tenant branding rules. Palette ids must match {@code branding/palettes.ts}; icon ids must match
 * {@code branding/icons.ts} and the {@code tenant_icon_ck} check.
 */
public final class TenantBranding {

    public static final String DEFAULT_APP_NAME = "Olympus";
    public static final String DEFAULT_PALETTE_ID = "olympus";
    /** Temple mark — the glyph the shell used before icons were configurable. */
    public static final String DEFAULT_ICON_ID = "olympus";
    public static final int MAX_APP_NAME_LENGTH = 40;
    public static final Set<String> PALETTE_IDS = Set.of(
            "olympus", "forest", "sunset", "slate", "ocean", "amber", "violet", "crimson");
    public static final Set<String> ICON_IDS = Set.of(
            "olympus", "building", "bolt", "leaf", "sun", "moon", "shield", "compass",
            "rocket", "hexagon", "waves", "mountain", "star", "flame", "crown", "globe",
            "anchor", "diamond", "atom", "droplet", "feather", "spark", "key", "paw");

    private TenantBranding() {
    }

    public static boolean isPalette(String id) {
        return id != null && PALETTE_IDS.contains(id);
    }

    public static boolean isIcon(String id) {
        return id != null && ICON_IDS.contains(id);
    }

    /** Known icon id, or {@link #DEFAULT_ICON_ID} when the stored value is missing or no longer in the catalog. */
    public static String resolveIcon(String id) {
        if (id == null) {
            return DEFAULT_ICON_ID;
        }
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        return ICON_IDS.contains(normalized) ? normalized : DEFAULT_ICON_ID;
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
