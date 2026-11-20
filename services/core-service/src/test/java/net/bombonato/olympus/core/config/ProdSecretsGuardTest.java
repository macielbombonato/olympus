package net.bombonato.olympus.core.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;

import net.bombonato.olympus.common.config.OlympusProperties;

class ProdSecretsGuardTest {

    private static ProdSecretsGuard guard(String internalKey, String dbPassword) {
        OlympusProperties props = new OlympusProperties();
        props.setInternalKey(internalKey);
        MockEnvironment env = new MockEnvironment();
        if (dbPassword != null) {
            env.setProperty("spring.datasource.password", dbPassword);
        }
        return new ProdSecretsGuard(props, env);
    }

    @Test
    void refusesDevelopmentDefaultsInProd() {
        var args = new DefaultApplicationArguments();
        assertThatThrownBy(() -> guard(ProdSecretRules.DEV_INTERNAL_KEY, "s3cret").run(args))
                .hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> guard(" ", "s3cret").run(args)).hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> guard("real-key", null).run(args)).hasMessageContaining("DB_PASSWORD");
        assertThatThrownBy(() -> guard("real-key", " ").run(args)).hasMessageContaining("DB_PASSWORD");
        assertThatThrownBy(() -> guard("real-key", ProdSecretRules.DEV_DB_PASSWORD).run(args))
                .hasMessageContaining("DB_PASSWORD");
        assertThatCode(() -> guard("real-key", "s3cret").run(args)).doesNotThrowAnyException();
    }
}
