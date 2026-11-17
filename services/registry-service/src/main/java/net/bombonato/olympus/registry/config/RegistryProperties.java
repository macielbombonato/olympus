package net.bombonato.olympus.registry.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Registry-specific settings ({@code olympus.registry.*}). */
@ConfigurationProperties(prefix = "olympus.registry")
public class RegistryProperties {

    /** Delay between two scheduled health-check rounds. */
    private Duration healthInterval = Duration.ofSeconds(30);

    /** Connect/read timeout for manifest and health calls to modules. */
    private Duration manifestTimeout = Duration.ofSeconds(5);

    public Duration getHealthInterval() {
        return healthInterval;
    }

    public void setHealthInterval(Duration healthInterval) {
        this.healthInterval = healthInterval;
    }

    public Duration getManifestTimeout() {
        return manifestTimeout;
    }

    public void setManifestTimeout(Duration manifestTimeout) {
        this.manifestTimeout = manifestTimeout;
    }
}
