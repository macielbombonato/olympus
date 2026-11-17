package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.util.Base64;

import org.junit.jupiter.api.Test;

class CryptoServiceTest {

    @Test
    void roundTripsAndUsesAFreshIv() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        CryptoService crypto = new CryptoService(Base64.getEncoder().encodeToString(raw));

        String first = crypto.encrypt("senha-çãõ / smtp");
        String second = crypto.encrypt("senha-çãõ / smtp");

        assertThat(crypto.decrypt(first)).isEqualTo("senha-çãõ / smtp");
        assertThat(second).isNotEqualTo(first);
    }

    @Test
    void rejectsTamperedCiphertextAndWrongKeyLength() {
        CryptoService crypto = new CryptoService(Base64.getEncoder().encodeToString(new byte[32]));
        byte[] encoded = Base64.getDecoder().decode(crypto.encrypt("secret"));
        encoded[encoded.length - 1] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(encoded);

        assertThatThrownBy(() -> crypto.decrypt(tampered)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CryptoService(Base64.getEncoder().encodeToString(new byte[16])))
                .isInstanceOf(IllegalStateException.class);
    }
}
