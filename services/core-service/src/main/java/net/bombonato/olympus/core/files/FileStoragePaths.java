package net.bombonato.olympus.core.files;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;

import net.bombonato.olympus.common.web.ApiException;

/** Builds storage paths from sanitized segments. The original filename is never part of the path. */
public final class FileStoragePaths {

    public static final Pattern SEGMENT = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern TENANT = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Pattern EXTENSION = Pattern.compile("^\\.[a-z0-9]{1,8}$");

    private FileStoragePaths() {
    }

    public static String segment(String value, String field) {
        if (value == null || !SEGMENT.matcher(value).matches() || ".".equals(value) || "..".equals(value)) {
            throw ApiException.badRequest("Invalid " + field);
        }
        return value;
    }

    public static String tenantSegment(String tenantKey) {
        if (tenantKey == null || !TENANT.matcher(tenantKey).matches()
                || tenantKey.contains("..") || tenantKey.contains("/") || tenantKey.contains("\\")
                || ".".equals(tenantKey) || "..".equals(tenantKey)) {
            throw ApiException.badRequest("Invalid tenant");
        }
        return tenantKey;
    }

    /** Display name only. Path separators and control characters are stripped. */
    public static String originalName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "file";
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}\"]", "");
        if (name.isBlank() || ".".equals(name) || "..".equals(name)) {
            return "file";
        }
        if (name.length() > 255) {
            name = name.substring(name.length() - 255);
        }
        return name;
    }

    public static String relative(String tenantKey, String entity, String entityId, UUID id, String extension) {
        String ext = extension == null ? "" : extension;
        if (!ext.isEmpty() && !EXTENSION.matcher(ext).matches()) {
            throw ApiException.badRequest("Invalid file extension");
        }
        return tenantSegment(tenantKey) + "/" + segment(entity, "entity") + "/"
                + segment(entityId, "entityId") + "/" + id + ext;
    }

    public static Path resolveStored(Path filesDir, String storedPath) {
        if (filesDir == null || storedPath == null || storedPath.isBlank() || storedPath.indexOf('\0') >= 0) {
            throw ApiException.badRequest("Invalid stored path");
        }
        Path root = filesDir.toAbsolutePath().normalize();
        Path target = root.resolve(storedPath).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
            throw ApiException.badRequest("Invalid stored path");
        }
        return target;
    }

    public static String inlineDisposition(String name) {
        return "inline; filename*=UTF-8''" + rfc5987(originalName(name));
    }

    static String rfc5987(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (byte b : bytes) {
            int c = b & 0xff;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                sb.append((char) c);
            } else {
                sb.append('%');
                sb.append(Character.toUpperCase(Character.forDigit(c >>> 4, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(c & 0xf, 16)));
            }
        }
        return sb.toString();
    }
}
