package net.bombonato.olympus.auth.backup;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import net.bombonato.olympus.common.backup.BackupHooks;

/**
 * Tenant SMTP passwords are stored encrypted with {@code OLYMPUS_ENCRYPTION_KEY}. The dump carries a one-way
 * fingerprint of that key so a restore can warn when the new instance uses a different key (those passwords would
 * no longer decrypt). The fingerprint is a truncated, domain-separated SHA-256 of a random 256-bit key and reveals
 * nothing usable about it.
 */
public class EncryptionKeyFingerprintHooks implements BackupHooks {

    public static final String META_KEY = "encryptionKeyFingerprint";

    private final String fingerprint;

    public EncryptionKeyFingerprintHooks(String encryptionKey) {
        this.fingerprint = fingerprint(encryptionKey);
    }

    @Override
    public Map<String, String> exportMetadata() {
        return Map.of(META_KEY, fingerprint);
    }

    @Override
    public List<String> validateMetadata(Map<String, String> metadata) {
        String other = metadata == null ? null : metadata.get(META_KEY);
        if (other != null && !other.equals(fingerprint)) {
            return List.of("OLYMPUS_ENCRYPTION_KEY differs from the instance that created the backup: tenant SMTP "
                    + "passwords and SSO client secrets will not decrypt until the original key is configured or they "
                    + "are re-entered");
        }
        return List.of();
    }

    static String fingerprint(String key) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(("olympus-backup-key-fingerprint:" + (key == null ? "" : key.trim()))
                    .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
