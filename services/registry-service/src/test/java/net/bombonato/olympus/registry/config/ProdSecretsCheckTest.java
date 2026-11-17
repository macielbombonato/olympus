package net.bombonato.olympus.registry.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProdSecretsCheckTest {

    @Test
    void rejectsDevDefaults() {
        assertThatThrownBy(() -> ProdSecretsCheck.verify("dev-internal-key-change-me", "s3cret"))
                .hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify("", "s3cret")).hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify("k3y", "olympus")).hasMessageContaining("DB_PASSWORD");
        assertThatThrownBy(() -> ProdSecretsCheck.verify("k3y", null)).hasMessageContaining("DB_PASSWORD");
    }

    @Test
    void acceptsRealSecrets() {
        assertThatCode(() -> ProdSecretsCheck.verify("k3y", "s3cret")).doesNotThrowAnyException();
    }
}
