package net.bombonato.olympus.common.backup;

import java.util.Collection;
import java.util.Comparator;

/** Orders Flyway versions ("1", "2.1", "3_1") numerically, part by part. */
public final class SchemaVersions {

    public static final Comparator<String> ORDER = SchemaVersions::compare;

    private SchemaVersions() {
    }

    public static int compare(String a, String b) {
        String[] left = parts(a);
        String[] right = parts(b);
        int length = Math.max(left.length, right.length);
        for (int i = 0; i < length; i++) {
            long l = i < left.length ? number(left[i]) : 0;
            long r = i < right.length ? number(right[i]) : 0;
            if (l != r) {
                return Long.compare(l, r);
            }
        }
        return 0;
    }

    public static String max(Collection<String> versions) {
        return versions.stream().filter(v -> v != null && !v.isBlank()).max(ORDER).orElse(null);
    }

    private static String[] parts(String version) {
        if (version == null || version.isBlank()) {
            return new String[0];
        }
        return version.trim().split("[._]");
    }

    private static long number(String part) {
        try {
            return Long.parseLong(part);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid schema version part: " + part);
        }
    }
}
