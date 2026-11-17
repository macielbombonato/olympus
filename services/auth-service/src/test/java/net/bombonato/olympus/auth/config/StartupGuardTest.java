package net.bombonato.olympus.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import net.bombonato.olympus.common.config.OlympusProperties;

class StartupGuardTest {

    @Test
    void devProfileFillsBlankRootPasswordAndEncryptionKey() {
        AuthProperties auth = new AuthProperties();
        auth.setRootPassword("  ");
        auth.setEncryptionKey("");
        Environment environment = mock(Environment.class);
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        StartupGuard guard = new StartupGuard(auth, new OlympusProperties(), environment);

        guard.afterPropertiesSet();

        assertThat(auth.getRootPassword()).isEqualTo(AuthProperties.DEV_ROOT_PASSWORD);
        assertThat(auth.getEncryptionKey()).isEqualTo(AuthProperties.DEV_ENCRYPTION_KEY);
    }

    @Test
    void prodProfileRefusesDevDefaultsWithoutEchoingThem() {
        AuthProperties auth = new AuthProperties();
        auth.setRootPassword(AuthProperties.DEV_ROOT_PASSWORD);
        auth.setEncryptionKey(AuthProperties.DEV_ENCRYPTION_KEY);
        OlympusProperties olympus = new OlympusProperties();
        olympus.setInternalKey(AuthProperties.DEV_INTERNAL_KEY);
        Environment environment = mock(Environment.class);
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);
        when(environment.getProperty("spring.datasource.password")).thenReturn(AuthProperties.DEV_DB_PASSWORD);

        assertThatThrownBy(() -> new StartupGuard(auth, olympus, environment).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OLYMPUS_ROOT_PASSWORD")
                .hasMessageContaining("OLYMPUS_ENCRYPTION_KEY")
                .hasMessageContaining("OLYMPUS_INTERNAL_KEY")
                .hasMessageContaining("DB_PASSWORD")
                .satisfies(ex -> {
                    assertThat(ex.getMessage()).doesNotContain(AuthProperties.DEV_ROOT_PASSWORD);
                    assertThat(ex.getMessage()).doesNotContain(AuthProperties.DEV_ENCRYPTION_KEY);
                });
    }

    @Test
    void prodProfileStartsWhenSecretsAreReal() {
        AuthProperties auth = new AuthProperties();
        auth.setRootPassword("A-real-root-password");
        auth.setEncryptionKey(Base64.getEncoder().encodeToString(new byte[32]));
        OlympusProperties olympus = new OlympusProperties();
        olympus.setInternalKey("prod-internal-key");
        Environment environment = mock(Environment.class);
        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);
        when(environment.getProperty("spring.datasource.password")).thenReturn("prod-db-password");

        assertThatCode(() -> new StartupGuard(auth, olympus, environment).afterPropertiesSet()).doesNotThrowAnyException();
    }

    @Test
    void policyRejectsShortEncryptionKeys() {
        assertThat(SecretPolicy.problems("A-real-root-password", Base64.getEncoder().encodeToString(new byte[8]),
                "prod-internal-key", "prod-db-password")).anyMatch(item -> item.contains("OLYMPUS_ENCRYPTION_KEY"));
    }
}
