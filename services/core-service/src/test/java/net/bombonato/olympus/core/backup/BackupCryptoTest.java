package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;

class BackupCryptoTest {

    private static final char[] PASSWORD = "correct horse battery".toCharArray();
    private static final int ITERATIONS = 1_000;
    private static final int SEGMENT = 1024;

    private static byte[] encrypt(byte[] plain, char[] password) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream enc = BackupCrypto.encrypt(out, password, ITERATIONS, SEGMENT)) {
            enc.write(plain);
        }
        return out.toByteArray();
    }

    private static byte[] decrypt(byte[] sealed, char[] password) throws IOException {
        try (InputStream in = BackupCrypto.decrypt(new ByteArrayInputStream(sealed), password)) {
            return in.readAllBytes();
        }
    }

    private static byte[] random(int size) {
        byte[] bytes = new byte[size];
        new Random(size).nextBytes(bytes);
        return bytes;
    }

    private static void assertCode(byte[] sealed, char[] password, BackupErrorCode code) {
        assertThatThrownBy(() -> decrypt(sealed, password)).isInstanceOfSatisfying(BackupException.class,
                ex -> assertThat(ex.code()).isEqualTo(code));
    }

    @Test
    void roundTripsAnySizeAcrossSegments() throws IOException {
        for (int size : new int[] {0, 1, SEGMENT - 1, SEGMENT, SEGMENT + 1, 3 * SEGMENT, 5000}) {
            byte[] plain = random(size);
            byte[] sealed = encrypt(plain, PASSWORD);
            assertThat(BackupCrypto.isEncrypted(sealed)).isTrue();
            assertThat(decrypt(sealed, PASSWORD)).as("size %d", size).isEqualTo(plain);
        }
    }

    @Test
    void singleByteWritesAndReads() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OutputStream enc = BackupCrypto.encrypt(out, PASSWORD, ITERATIONS, SEGMENT);
        enc.write('o');
        enc.write('k');
        enc.flush();
        enc.close();
        enc.close();
        assertThatThrownBy(() -> enc.write(1)).isInstanceOf(IOException.class);

        InputStream in = BackupCrypto.decrypt(new ByteArrayInputStream(out.toByteArray()), PASSWORD);
        assertThat(in.read()).isEqualTo('o');
        assertThat(in.read()).isEqualTo('k');
        assertThat(in.read()).isEqualTo(-1);
        assertThat(in.read(new byte[4], 0, 0)).isZero();
        assertThat(in.read(new byte[4], 0, 4)).isEqualTo(-1);
    }

    @Test
    void wrongOrMissingPasswordIsDetectedBeforeAnyData() throws IOException {
        byte[] sealed = encrypt(random(100), PASSWORD);
        assertCode(sealed, "wrong password!!".toCharArray(), BackupErrorCode.WRONG_PASSWORD);
        assertCode(sealed, new char[0], BackupErrorCode.PASSWORD_REQUIRED);
        assertCode(sealed, null, BackupErrorCode.PASSWORD_REQUIRED);
    }

    @Test
    void tamperingAndTruncationAreDetected() throws IOException {
        byte[] sealed = encrypt(random(3 * SEGMENT + 10), PASSWORD);

        byte[] flipped = sealed.clone();
        flipped[BackupCrypto.HEADER_LENGTH + 5] ^= 1;
        assertCode(flipped, PASSWORD, BackupErrorCode.CORRUPTED);

        int fullSegments = BackupCrypto.HEADER_LENGTH + 2 * (SEGMENT + BackupCrypto.TAG_LENGTH);
        assertCode(Arrays.copyOf(sealed, fullSegments), PASSWORD, BackupErrorCode.CORRUPTED);
        assertCode(Arrays.copyOf(sealed, sealed.length - 3), PASSWORD, BackupErrorCode.CORRUPTED);
        assertCode(Arrays.copyOf(sealed, BackupCrypto.HEADER_LENGTH + 4), PASSWORD, BackupErrorCode.CORRUPTED);
        assertCode(Arrays.copyOf(sealed, 10), PASSWORD, BackupErrorCode.CORRUPTED);

        byte[] header = sealed.clone();
        header[BackupCrypto.HEADER_LENGTH - 1] ^= 1;
        assertCode(header, PASSWORD, BackupErrorCode.WRONG_PASSWORD);
    }

    @Test
    void headerValidation() throws IOException {
        byte[] sealed = encrypt(random(10), PASSWORD);

        byte[] magic = sealed.clone();
        magic[0] = 'X';
        assertCode(magic, PASSWORD, BackupErrorCode.UNSUPPORTED_FORMAT);
        assertThat(BackupCrypto.isEncrypted(magic)).isFalse();
        assertThat(BackupCrypto.isEncrypted(null)).isFalse();
        assertThat(BackupCrypto.isEncrypted(new byte[2])).isFalse();

        byte[] version = sealed.clone();
        version[BackupCrypto.MAGIC.length] = 9;
        assertCode(version, PASSWORD, BackupErrorCode.UNSUPPORTED_FORMAT);

        byte[] kdf = sealed.clone();
        kdf[BackupCrypto.MAGIC.length + 1] = 9;
        assertCode(kdf, PASSWORD, BackupErrorCode.UNSUPPORTED_FORMAT);

        for (int iterations : new int[] {1, BackupCrypto.MAX_ITERATIONS + 1}) {
            byte[] bad = sealed.clone();
            ByteBuffer.wrap(bad).putInt(BackupCrypto.MAGIC.length + 2, iterations);
            assertCode(bad, PASSWORD, BackupErrorCode.CORRUPTED);
        }

        int segmentOffset = BackupCrypto.MAGIC.length + 2 + 4 + BackupCrypto.SALT_LENGTH + BackupCrypto.PREFIX_LENGTH;
        for (int segment : new int[] {10, Integer.MAX_VALUE}) {
            byte[] bad = sealed.clone();
            ByteBuffer.wrap(bad).putInt(segmentOffset, segment);
            assertCode(bad, PASSWORD, BackupErrorCode.CORRUPTED);
        }
    }

    @Test
    void iterationsAreBounded() {
        assertThatThrownBy(() -> BackupCrypto.encrypt(new ByteArrayOutputStream(), PASSWORD, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BackupCrypto.encrypt(new ByteArrayOutputStream(), PASSWORD,
                BackupCrypto.MAX_ITERATIONS + 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void defaultSegmentSizeWorks() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream enc = BackupCrypto.encrypt(out, PASSWORD, ITERATIONS)) {
            enc.write(random(10));
        }
        assertThat(decrypt(out.toByteArray(), PASSWORD)).hasSize(10);
    }

    @Test
    void nonceEncodesCounterAndLastFlag() {
        byte[] prefix = new byte[BackupCrypto.PREFIX_LENGTH];
        byte[] nonce = BackupCrypto.nonce(prefix, 7, true);
        assertThat(nonce).hasSize(12);
        assertThat(ByteBuffer.wrap(nonce).getInt(BackupCrypto.PREFIX_LENGTH)).isEqualTo(7);
        assertThat(nonce[11]).isEqualTo((byte) 1);
        assertThat(BackupCrypto.nonce(prefix, 7, false)[11]).isZero();
    }
}
