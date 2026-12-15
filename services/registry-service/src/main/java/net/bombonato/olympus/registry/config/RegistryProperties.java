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

    /** Opt-in module-deployer base URL (empty = hosted module installation disabled). */
    private String deployerUrl = "";

    /** Dedicated shared key sent in {@code X-Olympus-Deployer-Key} to the opt-in module-deployer. */
    private String deployerKey = "";

    /** Read timeout for module-deployer HTTP calls. */
    private Duration deployerTimeout = Duration.ofSeconds(60);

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

    public String getDeployerUrl() {
        return deployerUrl;
    }

    public void setDeployerUrl(String deployerUrl) {
        this.deployerUrl = deployerUrl == null ? "" : deployerUrl.trim();
    }

    public String getDeployerKey() {
        return deployerKey;
    }

    public void setDeployerKey(String deployerKey) {
        this.deployerKey = deployerKey == null ? "" : deployerKey.trim();
    }

    public Duration getDeployerTimeout() {
        return deployerTimeout;
    }

    public void setDeployerTimeout(Duration deployerTimeout) {
        this.deployerTimeout = deployerTimeout;
    }

    public boolean isDeployerEnabled() {
        return deployerUrl != null && !deployerUrl.isBlank();
    }
}
