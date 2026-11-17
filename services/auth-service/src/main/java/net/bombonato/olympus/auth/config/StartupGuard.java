package net.bombonato.olympus.auth.config;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import net.bombonato.olympus.common.config.OlympusProperties;

/**
 * Fails fast under the {@code prod} profile when secrets are missing or still the dev defaults.
 * Outside prod, a blank root password is replaced with the documented development password.
 */
@Component("startupGuard")
public class StartupGuard implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(StartupGuard.class);

    private final AuthProperties auth;
    private final OlympusProperties olympus;
    private final Environment environment;

    public StartupGuard(AuthProperties auth, OlympusProperties olympus, Environment environment) {
        this.auth = auth;
        this.olympus = olympus;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            List<String> problems = SecretPolicy.problems(
                    auth.getRootPassword(),
                    auth.getEncryptionKey(),
                    olympus.getInternalKey(),
                    environment.getProperty("spring.datasource.password"));
            if (!problems.isEmpty()) {
                throw new IllegalStateException(
                        "Refusing to start with insecure production configuration: " + String.join("; ", problems));
            }
            return;
        }
        if (auth.getRootPassword() == null || auth.getRootPassword().isBlank()) {
            auth.setRootPassword(AuthProperties.DEV_ROOT_PASSWORD);
            log.warn("OLYMPUS_ROOT_PASSWORD is blank; using the development default. Do not use this password outside local development.");
        }
        if (auth.getEncryptionKey() == null || auth.getEncryptionKey().isBlank()) {
            auth.setEncryptionKey(AuthProperties.DEV_ENCRYPTION_KEY);
            log.warn("OLYMPUS_ENCRYPTION_KEY is blank; using the development key. Do not use it outside local development.");
        }
    }
}
