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
        verify(environment.getProperty("olympus.internal-key"), environment.getProperty("spring.datasource.password"));
    }

    static void verify(String internalKey, String dbPassword) {
        if (internalKey == null || internalKey.isBlank() || DEV_INTERNAL_KEY.equals(internalKey)) {
            throw new IllegalStateException("OLYMPUS_INTERNAL_KEY must be set to a non-default value in the prod profile");
        }
        if (dbPassword == null || dbPassword.isBlank() || DEV_DB_PASSWORD.equals(dbPassword)) {
            throw new IllegalStateException("DB_PASSWORD must be set to a non-default value in the prod profile");
        }
    }
}
