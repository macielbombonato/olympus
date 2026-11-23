package net.bombonato.olympus.sdk.autoconfigure;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.manifest.ModuleManifestController;

/** Logs, once the module is ready, the exact URLs an admin needs to register it in Olympus. */
public class ModuleStartupLogger implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(ModuleStartupLogger.class);
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "0.0.0.0", "::1", "[::1]");

    private final ModuleManifest manifest;
    private final OlympusModuleProperties props;

    public ModuleStartupLogger(ModuleManifest manifest, OlympusModuleProperties props) {
        this.manifest = manifest;
        this.props = props;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Environment env = event.getApplicationContext().getEnvironment();
        int port = event.getApplicationContext() instanceof WebServerApplicationContext web && web.getWebServer() != null
                ? web.getWebServer().getPort()
                : env.getProperty("server.port", Integer.class, 8080);
        String baseUrl = baseUrl(props.getPublicBaseUrl(), env.getProperty("spring.application.name"),
                System.getenv("HOSTNAME"), port);
        lines(baseUrl).forEach(log::info);
        if (isLocal(baseUrl)) {
            log.warn("Base URL {} points to localhost: registry and gateway run in other containers and cannot reach it. "
                    + "Set OLYMPUS_MODULE_BASE_URL (olympus.module.public-base-url) to http://<service>:<port>.", baseUrl);
        }
    }

    List<String> lines(String baseUrl) {
        String ui = manifest.ui() == null ? "(none)" : manifest.ui().url();
        String backup = manifest.supportsBackup()
                ? manifest.backup().exportPath() + " | " + manifest.backup().importPath()
                : "not supported (module data stays out of the platform backup)";
        return List.of(
                "Olympus module '" + manifest.key() + "' ready",
                "Register in Olympus with base URL: " + baseUrl,
                "Manifest: " + baseUrl + ModuleManifestController.PATH,
                "Gateway path: " + manifest.gatewayPath(),
                "UI: " + ui,
                "Platform backup: " + backup);
    }

    static String baseUrl(String configured, String applicationName, String hostname, int port) {
        if (configured != null && !configured.isBlank()) {
            String trimmed = configured.trim();
            return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        }
        String host = applicationName != null && !applicationName.isBlank() ? applicationName
                : hostname != null && !hostname.isBlank() ? hostname : "localhost";
        return "http://" + host + ":" + port;
    }

    static boolean isLocal(String baseUrl) {
        try {
            String host = URI.create(baseUrl).getHost();
            return host == null || LOCAL_HOSTS.contains(host.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return true;
        }
    }
}
