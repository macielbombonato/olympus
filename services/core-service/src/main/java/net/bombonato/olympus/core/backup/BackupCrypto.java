package net.bombonato.olympus.core.backup;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;

/**
 * Password-based streaming encryption of a backup file (constant memory, any size).
 * <p>
 * Key: PBKDF2-HMAC-SHA256(password, 16-byte random salt, iterations) → 64 bytes = AES-256 key ‖ HMAC key.
 * Body: the plaintext is cut into 1 MiB segments, each sealed with AES-256-GCM (128-bit tag). The 12-byte nonce is
 * a random 7-byte prefix ‖ 32-bit segment counter ‖ last-segment flag, and the whole header is authenticated as
 * associated data, so reordering, truncation, header tampering or a wrong password are all detected.
 * A 16-byte HMAC key check in the header tells a wrong password apart from a corrupted file.
 *
 * <pre>
 * "OLYBKENC" | version(1)=1 | kdf(1)=1 | iterations(int32) | salt(16) | noncePrefix(7) | segmentSize(int32) | keyCheck(16)
 * segment*  (segmentSize + 16 bytes, the last one may be shorter)
 * </pre>
 */
public final class BackupCrypto {

    public static final byte[] MAGIC = "OLYBKENC".getBytes(StandardCharsets.US_ASCII);
    static final int VERSION = 1;
    static final int KDF_PBKDF2_SHA256 = 1;
    static final int SALT_LENGTH = 16;
    static final int PREFIX_LENGTH = 7;
    static final int TAG_LENGTH = 16;
    static final int KEY_CHECK_LENGTH = 16;
    static final int DEFAULT_SEGMENT = 1024 * 1024;
    static final int MIN_ITERATIONS = 1_000;
    static final int MAX_ITERATIONS = 10_000_000;
    static final int HEADER_LENGTH = MAGIC.length + 2 + 4 + SALT_LENGTH + PREFIX_LENGTH + 4 + KEY_CHECK_LENGTH;
    private static final byte[] KEY_CHECK_LABEL = "olympus-backup-key-check".getBytes(StandardCharsets.US_ASCII);
    private static final SecureRandom RANDOM = new SecureRandom();

    private BackupCrypto() {
    }

    /** True when the first bytes of a file are the encrypted-backup magic. */
    public static boolean isEncrypted(byte[] head) {
        return head != null && head.length >= MAGIC.length && Arrays.equals(Arrays.copyOf(head, MAGIC.length), MAGIC);
    }

    public static OutputStream encrypt(OutputStream out, char[] password, int iterations) throws IOException {
        return encrypt(out, password, iterations, DEFAULT_SEGMENT);
    }

    static OutputStream encrypt(OutputStream out, char[] password, int iterations, int segmentSize) throws IOException {
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("PBKDF2 iterations out of range");
        }
        byte[] salt = random(SALT_LENGTH);
        byte[] prefix = random(PREFIX_LENGTH);
        Keys keys = derive(password, salt, iterations);
        ByteArrayOutputStream headerBytes = new ByteArrayOutputStream(HEADER_LENGTH);
        DataOutputStream header = new DataOutputStream(headerBytes);
        header.write(MAGIC);
        header.writeByte(VERSION);
        header.writeByte(KDF_PBKDF2_SHA256);
        header.writeInt(iterations);
        header.write(salt);
        header.write(prefix);
        header.writeInt(segmentSize);
        header.write(keys.check());
        byte[] aad = headerBytes.toByteArray();
        out.write(aad);
        return new EncryptingOutputStream(out, keys.aes(), prefix, aad, segmentSize);
    }

    public static InputStream decrypt(InputStream in, char[] password) throws IOException {
        DataInputStream data = new DataInputStream(in);
        byte[] aad = new byte[HEADER_LENGTH];
        try {
            data.readFully(aad);
        } catch (EOFException ex) {
            throw new BackupException(BackupErrorCode.CORRUPTED, "Encrypted backup header is truncated");
        }
        ByteBuffer header = ByteBuffer.wrap(aad);
        byte[] magic = new byte[MAGIC.length];
        header.get(magic);
        if (!Arrays.equals(magic, MAGIC)) {
            throw new BackupException(BackupErrorCode.UNSUPPORTED_FORMAT, "Not an encrypted Olympus backup");
        }
        int version = header.get();
        int kdf = header.get();
        int iterations = header.getInt();
        if (version != VERSION || kdf != KDF_PBKDF2_SHA256) {
            throw new BackupException(BackupErrorCode.UNSUPPORTED_FORMAT, "Unsupported backup encryption version");
        }
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw new BackupException(BackupErrorCode.CORRUPTED, "Invalid key derivation parameters");
        }
        byte[] salt = new byte[SALT_LENGTH];
        header.get(salt);
        byte[] prefix = new byte[PREFIX_LENGTH];
        header.get(prefix);
        int segmentSize = header.getInt();
        if (segmentSize < 1024 || segmentSize > 64 * 1024 * 1024) {
            throw new BackupException(BackupErrorCode.CORRUPTED, "Invalid segment size");
        }
        byte[] check = new byte[KEY_CHECK_LENGTH];
        header.get(check);
        if (password == null || password.length == 0) {
            throw new BackupException(BackupErrorCode.PASSWORD_REQUIRED, "This backup is encrypted: a password is required");
        }
        Keys keys = derive(password, salt, iterations);
        if (!MessageDigest.isEqual(check, keys.check())) {
            throw new BackupException(BackupErrorCode.WRONG_PASSWORD, "Wrong backup password");
        }
        return new DecryptingInputStream(data, keys.aes(), prefix, aad, segmentSize);
    }

    private record Keys(SecretKeySpec aes, byte[] check) {
    }

    private static Keys derive(char[] password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 512);
        try {
            byte[] material = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            try {
                SecretKeySpec aes = new SecretKeySpec(material, 0, 32, "AES");
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(material, 32, 32, "HmacSHA256"));
                return new Keys(aes, Arrays.copyOf(mac.doFinal(KEY_CHECK_LABEL), KEY_CHECK_LENGTH));
            } finally {
                Arrays.fill(material, (byte) 0);
            }
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Key derivation unavailable", ex);
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    static byte[] nonce(byte[] prefix, int counter, boolean last) {
        return ByteBuffer.allocate(12).put(prefix).putInt(counter).put((byte) (last ? 1 : 0)).array();
    }

    static Cipher cipher(int mode, SecretKeySpec key, byte[] prefix, int counter, boolean last, byte[] aad) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_LENGTH * 8, nonce(prefix, counter, last)));
            cipher.updateAAD(aad);
            return cipher;
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("AES-GCM unavailable", ex);
        }
    }

    static final class EncryptingOutputStream extends OutputStream {

        private final OutputStream out;
        private final SecretKeySpec key;
        private final byte[] prefix;
        private final byte[] aad;
        private final byte[] buffer;
        private int length;
        private int counter;
        private boolean closed;

        EncryptingOutputStream(OutputStream out, SecretKeySpec key, byte[] prefix, byte[] aad, int segmentSize) {
            this.out = out;
            this.key = key;
            this.prefix = prefix;
            this.aad = aad;
            this.buffer = new byte[segmentSize];
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (closed) {
                throw new IOException("Stream closed");
            }
            while (len > 0) {
                if (length == buffer.length) {
                    seal(false);
                }
                int n = Math.min(len, buffer.length - length);
                System.arraycopy(b, off, buffer, length, n);
                length += n;
                off += n;
                len -= n;
            }
        }

        private void seal(boolean last) throws IOException {
            if (counter == Integer.MAX_VALUE) {
                throw new IOException("Backup too large for one encrypted stream");
            }
            try {
                out.write(cipher(Cipher.ENCRYPT_MODE, key, prefix, counter++, last, aad).doFinal(buffer, 0, length));
            } catch (GeneralSecurityException ex) {
                throw new IOException("Encryption failed", ex);
            }
            length = 0;
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() throws IOException {
            if (closed) {
                return;
            }
            closed = true;
            try {
                seal(true);
                out.flush();
            } finally {
                out.close();
            }
        }
    }

    static final class DecryptingInputStream extends InputStream {

        private final DataInputStream in;
        private final SecretKeySpec key;
        private final byte[] prefix;
        private final byte[] aad;
        private final byte[] sealed;
        private byte[] plain = new byte[0];
        private int position;
        private int counter;
        private boolean finished;
        private int lookahead = -2;

        DecryptingInputStream(DataInputStream in, SecretKeySpec key, byte[] prefix, byte[] aad, int segmentSize) {
            this.in = in;
            this.key = key;
            this.prefix = prefix;
            this.aad = aad;
            this.sealed = new byte[segmentSize + TAG_LENGTH];
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            while (position == plain.length) {
                if (finished) {
                    return -1;
                }
                nextSegment();
            }
            int n = Math.min(len, plain.length - position);
            System.arraycopy(plain, position, b, off, n);
            position += n;
            return n;
        }

        private void nextSegment() throws IOException {
            int filled = 0;
            if (lookahead >= 0) {
                sealed[filled++] = (byte) lookahead;
            }
            while (filled < sealed.length) {
                int n = in.read(sealed, filled, sealed.length - filled);
                if (n < 0) {
                    break;
                }
                filled += n;
            }
            lookahead = filled == sealed.length ? in.read() : -1;
            boolean last = lookahead < 0;
            if (filled < TAG_LENGTH) {
                throw new BackupException(BackupErrorCode.CORRUPTED, "Encrypted backup is truncated");
            }
            try {
                plain = cipher(Cipher.DECRYPT_MODE, key, prefix, counter++, last, aad).doFinal(sealed, 0, filled);
            } catch (AEADBadTagException ex) {
                throw new BackupException(BackupErrorCode.CORRUPTED,
                        "Encrypted backup is corrupted, truncated or was modified");
            } catch (GeneralSecurityException ex) {
                throw new IOException("Decryption failed", ex);
            }
            position = 0;
            finished = last;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }
}
