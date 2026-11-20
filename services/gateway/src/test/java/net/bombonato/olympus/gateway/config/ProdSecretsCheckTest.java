package net.bombonato.olympus.gateway.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;

class ProdSecretsCheckTest {

    private static ProdSecretsCheck check(MockEnvironment env) {
        ProdSecretsCheck check = new ProdSecretsCheck();
        check.setEnvironment(env);
        return check;
    }

    @Test
    void rejectsMissingBlankOrDevKeys() {
        assertThatThrownBy(() -> check(new MockEnvironment()).postProcessBeanFactory(new DefaultListableBeanFactory()))
                .hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify(" ")).hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify(ProdSecretsCheck.DEV_INTERNAL_KEY))
                .hasMessageContaining("OLYMPUS_INTERNAL_KEY");
    }

    @Test
    void acceptsARealKey() {
        assertThatCode(() -> check(new MockEnvironment().withProperty("olympus.internal-key", "s3cr3t"))
                .postProcessBeanFactory(new DefaultListableBeanFactory())).doesNotThrowAnyException();
    }
}
