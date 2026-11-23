package net.bombonato.olympus.auth.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** AES-256-GCM. Ciphertext is base64(12-byte IV || ciphertext+tag). */
public final class CryptoService {

    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public CryptoService(String base64Key) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key == null ? "" : base64Key.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("OLYMPUS_ENCRYPTION_KEY must be valid base64");
        }
        if (raw.length != 32) {
            throw new IllegalStateException("OLYMPUS_ENCRYPTION_KEY must decode to 32 bytes");
        }
        this.key = new SecretKeySpec(raw, "AES");
    }

    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            // nosemgrep: gcm-detection -- AES-GCM is intended: fresh random 96-bit IV per message (see above), 128-bit tag.
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            // nosemgrep: gcm-detection -- the IV is random per encryption and prepended to the ciphertext.
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] body = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + body.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(body, 0, out, iv.length, body.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Encryption failed", ex);
        }
    }

    public String decrypt(String ciphertext) {
        try {
            byte[] all = Base64.getDecoder().decode(ciphertext);
            if (all.length < IV_LENGTH + 2) {
                throw new IllegalArgumentException("Ciphertext is too short");
            }
            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(all, 0, iv, 0, IV_LENGTH);
            byte[] body = new byte[all.length - IV_LENGTH];
            System.arraycopy(all, IV_LENGTH, body, 0, body.length);
            // nosemgrep: gcm-detection -- decryption of the AES-GCM payload produced above (authenticated, tag verified).
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            // nosemgrep: gcm-detection -- the IV is read from the first IV_LENGTH bytes of the payload.
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unable to decrypt value");
        }
    }
}
