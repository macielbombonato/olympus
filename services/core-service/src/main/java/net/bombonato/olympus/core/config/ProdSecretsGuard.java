package net.bombonato.olympus.core.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import net.bombonato.olympus.common.config.OlympusProperties;

@Component
@Profile("prod")
public class ProdSecretsGuard implements ApplicationRunner {

    private final OlympusProperties olympus;
    private final Environment environment;

    public ProdSecretsGuard(OlympusProperties olympus, Environment environment) {
        this.olympus = olympus;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        ProdSecretRules.assertProdSecrets(olympus.getInternalKey(), environment.getProperty("spring.datasource.password"));
    }
}
