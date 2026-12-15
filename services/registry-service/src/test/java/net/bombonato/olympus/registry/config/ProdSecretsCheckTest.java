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
        assertThatCode(() -> ProdSecretsCheck.verify("k3y-internal-prod-value", "s3cret",
                "http://module-deployer:8099", "deployer-dedicated-key-with-32-chars"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsWeakOrSharedDeployerKeyWhenDeployerIsEnabled() {
        assertThatThrownBy(() -> ProdSecretsCheck.verify("internal-key", "s3cret", "http://module-deployer:8099", ""))
                .hasMessageContaining("OLYMPUS_DEPLOYER_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify("internal-key", "s3cret",
                "http://module-deployer:8099", "short"))
                .hasMessageContaining("OLYMPUS_DEPLOYER_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify("internal-key", "s3cret",
                "http://module-deployer:8099", "please-change-me-12345678901234"))
                .hasMessageContaining("OLYMPUS_DEPLOYER_KEY");
        String shared = "same-secret-key-length-more-than-24";
        assertThatThrownBy(() -> ProdSecretsCheck.verify(shared, "s3cret", "http://module-deployer:8099", shared))
                .hasMessageContaining("distinct");
    }
}
