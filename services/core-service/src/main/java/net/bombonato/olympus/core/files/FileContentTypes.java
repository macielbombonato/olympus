package net.bombonato.olympus.core.files;

import java.util.Locale;
import java.util.Map;

/** Whitelist for multipart Content-Type. Anything else is stored as application/octet-stream. */
public final class FileContentTypes {

    private static final Map<String, String> EXTENSIONS = Map.ofEntries(
            Map.entry("image/jpeg", ".jpg"),
            Map.entry("image/png", ".png"),
            Map.entry("image/gif", ".gif"),
            Map.entry("image/webp", ".webp"),
            Map.entry("image/bmp", ".bmp"),
            Map.entry("application/pdf", ".pdf"),
            Map.entry("text/plain", ".txt"),
            Map.entry("text/csv", ".csv"),
            Map.entry("application/json", ".json"),
            Map.entry("application/xml", ".xml"),
            Map.entry("text/xml", ".xml"),
            Map.entry("application/zip", ".zip"),
            Map.entry("application/octet-stream", ".bin"));

    private FileContentTypes() {
    }

    public static String sanitize(String raw) {
        String base = baseType(raw);
        if ("image/jpg".equals(base) || "image/pjpeg".equals(base)) {
            base = "image/jpeg";
        }
        if (!EXTENSIONS.containsKey(base)) {
            return "application/octet-stream";
        }
        return base;
    }

    public static String extension(String sanitized) {
        return EXTENSIONS.getOrDefault(sanitized, ".bin");
    }

    private static String baseType(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.toLowerCase(Locale.ROOT).trim();
        int semi = value.indexOf(';');
        if (semi >= 0) {
            value = value.substring(0, semi).trim();
        }
        return value;
    }
}
