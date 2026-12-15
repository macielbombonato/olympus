package net.bombonato.olympus.registry.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start under {@code prod} when secrets are missing or still set to development defaults.
 * Runs as a bean-factory post-processor so it fails before the datasource/Flyway are initialised.
 */
@Component
@Profile("prod")
public class ProdSecretsCheck implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String DEV_INTERNAL_KEY = "dev-internal-key-change-me";
    static final String DEV_DB_PASSWORD = "olympus";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        verify(environment.getProperty("olympus.internal-key"), environment.getProperty("spring.datasource.password"),
                environment.getProperty("olympus.registry.deployer-url"),
                environment.getProperty("olympus.registry.deployer-key"));
    }

    static void verify(String internalKey, String dbPassword) {
        verify(internalKey, dbPassword, null, null);
    }

    static void verify(String internalKey, String dbPassword, String deployerUrl, String deployerKey) {
        if (internalKey == null || internalKey.isBlank() || DEV_INTERNAL_KEY.equals(internalKey)) {
            throw new IllegalStateException("OLYMPUS_INTERNAL_KEY must be set to a non-default value in the prod profile");
        }
        if (dbPassword == null || dbPassword.isBlank() || DEV_DB_PASSWORD.equals(dbPassword)) {
            throw new IllegalStateException("DB_PASSWORD must be set to a non-default value in the prod profile");
        }
        if (deployerUrl != null && !deployerUrl.isBlank()) {
            if (deployerKey == null || deployerKey.isBlank() || deployerKey.length() < 24
                    || deployerKey.toLowerCase().contains("change-me")) {
                throw new IllegalStateException(
                        "OLYMPUS_DEPLOYER_KEY must be set (>= 24 chars, non-default) when OLYMPUS_DEPLOYER_URL is enabled");
            }
            if (deployerKey.equals(internalKey)) {
                throw new IllegalStateException("OLYMPUS_DEPLOYER_KEY must be distinct from OLYMPUS_INTERNAL_KEY");
            }
        }
    }
}
