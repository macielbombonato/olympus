package net.bombonato.olympus.auth.support;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class Texts {

    private Texts() {
    }

    public static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    public static String lower(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    public static String locale(String value) {
        String trimmed = trimToNull(value);
        return trimmed == null ? "en" : trimmed;
    }

    public static List<String> permissions(Collection<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .sorted()
                .toList();
    }
}
