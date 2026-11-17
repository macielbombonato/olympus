package net.bombonato.olympus.core;

public final class Strings {

    private Strings() {
    }

    public static String emptyIfBlank(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.trim();
    }

    /** LIKE term with `\`, `%` and `_` escaped. Blank input becomes an empty string (no filter). */
    public static String likeTerm(String value) {
        String trimmed = emptyIfBlank(value);
        if (trimmed.isEmpty()) {
            return "";
        }
        return trimmed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
