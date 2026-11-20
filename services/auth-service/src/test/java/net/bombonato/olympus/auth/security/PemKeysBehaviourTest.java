package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.security.interfaces.RSAPrivateKey;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.domain.SigningKey;

class PemKeysBehaviourTest {

    @Test
    void rejectsGarbageAndKeepsAStoredKidWhenItDiffers() {
        ActiveKey key = PemKeys.generate(2048);
        assertThatThrownBy(() -> PemKeys.parsePrivate("not a pem")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PKCS#8");
        assertThatThrownBy(() -> PemKeys.publicFrom(mock(RSAPrivateKey.class))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PKCS#8");

        SigningKey row = new SigningKey();
        row.setPrivatePem(PemKeys.toPrivatePem(key.privateKey()));
        row.setKid(null);
        assertThat(PemKeys.fromStored(row).kid()).isEqualTo(key.kid());
        row.setKid(key.kid());
        assertThat(PemKeys.fromStored(row).kid()).isEqualTo(key.kid());
        row.setKid("override");
        assertThat(PemKeys.fromStored(row).kid()).isEqualTo("override");
        assertThat(PemKeys.fromStored(row).publicKey().getModulus()).isEqualTo(key.publicKey().getModulus());
        assertThat(PemKeys.toPublicPem(key.publicKey())).contains("BEGIN PUBLIC KEY");
    }
}
