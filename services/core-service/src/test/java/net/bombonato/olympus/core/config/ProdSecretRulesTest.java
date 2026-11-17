package net.bombonato.olympus.core.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ProdSecretRulesTest {

    @Test
    void rejectsDevelopmentDefaults() {
        assertThrows(IllegalStateException.class,
                () -> ProdSecretRules.assertProdSecrets(ProdSecretRules.DEV_INTERNAL_KEY, "real-password"));
        assertThrows(IllegalStateException.class,
                () -> ProdSecretRules.assertProdSecrets("real-internal-key", ProdSecretRules.DEV_DB_PASSWORD));
        assertThrows(IllegalStateException.class, () -> ProdSecretRules.assertProdSecrets(" ", "real-password"));
        assertThrows(IllegalStateException.class, () -> ProdSecretRules.assertProdSecrets("real-internal-key", ""));
        assertDoesNotThrow(() -> ProdSecretRules.assertProdSecrets("real-internal-key", "real-password"));
    }
}
