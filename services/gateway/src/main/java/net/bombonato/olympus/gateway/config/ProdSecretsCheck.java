package net.bombonato.olympus.gateway.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Refuses to start under {@code prod} when the internal key is missing or still the development default. */
@Component
@Profile("prod")
public class ProdSecretsCheck implements BeanFactoryPostProcessor, EnvironmentAware {

    static final String DEV_INTERNAL_KEY = "dev-internal-key-change-me";

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        verify(environment.getProperty("olympus.internal-key"));
    }

    static void verify(String internalKey) {
        if (internalKey == null || internalKey.isBlank() || DEV_INTERNAL_KEY.equals(internalKey)) {
            throw new IllegalStateException("OLYMPUS_INTERNAL_KEY must be set to a non-default value in the prod profile");
        }
    }
}
