package net.bombonato.olympus.auth.config;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** Pure checks used by the production startup guard. Messages never include secret values. */
public final class SecretPolicy {

    private SecretPolicy() {
    }

    public static List<String> problems(String rootPassword, String encryptionKey, String internalKey, String dbPassword) {
        List<String> problems = new ArrayList<>();
        if (blankOr(rootPassword, AuthProperties.DEV_ROOT_PASSWORD)) {
            problems.add("OLYMPUS_ROOT_PASSWORD must be set to a non-default value");
        }
        if (badEncryptionKey(encryptionKey)) {
            problems.add("OLYMPUS_ENCRYPTION_KEY must be a non-default base64-encoded 32-byte key");
        }
        if (blankOr(internalKey, AuthProperties.DEV_INTERNAL_KEY)) {
            problems.add("OLYMPUS_INTERNAL_KEY must be set to a non-default value");
        }
        if (blankOr(dbPassword, AuthProperties.DEV_DB_PASSWORD)) {
            problems.add("DB_PASSWORD must be set to a non-default value");
        }
        return problems;
    }

    private static boolean badEncryptionKey(String encryptionKey) {
        if (encryptionKey == null || encryptionKey.isBlank() || encryptionKey.trim().equals(AuthProperties.DEV_ENCRYPTION_KEY)) {
            return true;
        }
        try {
            byte[] raw = Base64.getDecoder().decode(encryptionKey.trim());
            return raw.length != 32;
        } catch (IllegalArgumentException ex) {
            return true;
        }
    }

    private static boolean blankOr(String value, String devDefault) {
        return value == null || value.isBlank() || value.trim().equals(devDefault);
    }
}
