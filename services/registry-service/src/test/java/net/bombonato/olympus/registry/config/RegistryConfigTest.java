package net.bombonato.olympus.registry.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.client.RestClient;

import net.bombonato.olympus.registry.TestData;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModulePermissionEntity;

class RegistryConfigTest {

    @Test
    void prodCheckReadsTheEnvironment() {
        ProdSecretsCheck check = new ProdSecretsCheck();
        check.setEnvironment(new MockEnvironment().withProperty("olympus.internal-key", "real-key")
                .withProperty("spring.datasource.password", "real-pass"));
        assertThatCode(() -> check.postProcessBeanFactory(new DefaultListableBeanFactory())).doesNotThrowAnyException();

        check.setEnvironment(new MockEnvironment());
        assertThatThrownBy(() -> check.postProcessBeanFactory(new DefaultListableBeanFactory()))
                .hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify(null, "x")).hasMessageContaining("OLYMPUS_INTERNAL_KEY");
        assertThatThrownBy(() -> ProdSecretsCheck.verify("k", " ")).hasMessageContaining("DB_PASSWORD");
    }

    @Test
    void moduleRestClientIsBuiltWithTimeouts() {
        RegistryProperties props = new RegistryProperties();
        props.setManifestTimeout(Duration.ofSeconds(2));
        RestClient client = new ModuleHttpConfig().moduleRestClient(RestClient.builder(), props);
        assertThat(client).isNotNull();
    }

    /** JPA lifecycle callbacks (package-private, invoked by Hibernate) assign ids and timestamps. */
    @Test
    void entityLifecycleCallbacks() throws Exception {
        ModuleEntity m = new ModuleEntity();
        var prePersist = ModuleEntity.class.getDeclaredMethod("prePersist");
        var preUpdate = ModuleEntity.class.getDeclaredMethod("preUpdate");
        prePersist.setAccessible(true);
        preUpdate.setAccessible(true);
        prePersist.invoke(m);
        assertThat(m.getId()).isNotNull();
        assertThat(m.getCreatedAt()).isEqualTo(m.getUpdatedAt());
        UUID id = m.getId();
        prePersist.invoke(m);
        assertThat(m.getId()).isEqualTo(id);
        preUpdate.invoke(m);
        assertThat(m.getUpdatedAt()).isAfterOrEqualTo(m.getCreatedAt());
        m.setCreatedBy("a");
        m.setUpdatedBy("b");
        assertThat(m.getCreatedBy()).isEqualTo("a");
        assertThat(m.getUpdatedBy()).isEqualTo("b");
        assertThat(m.hasPermissions()).isFalse();

        ModulePermissionEntity p = TestData.module("x", true, List.of("X_READ"), List.of()).getPermissions().getFirst();
        var permPrePersist = ModulePermissionEntity.class.getDeclaredMethod("prePersist");
        permPrePersist.setAccessible(true);
        permPrePersist.invoke(p);
        UUID pid = p.getId();
        permPrePersist.invoke(p);
        assertThat(p.getId()).isEqualTo(pid).isNotNull();
    }
}
