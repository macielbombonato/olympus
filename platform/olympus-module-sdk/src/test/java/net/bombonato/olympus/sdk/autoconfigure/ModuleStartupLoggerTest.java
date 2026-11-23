package net.bombonato.olympus.sdk.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;

class ModuleStartupLoggerTest {

    private final ModuleManifest manifest = ModuleManifest.builder("example", "Example", "1.0.0")
            .ui("checklist").permission("EXAMPLE_TASK_READ", "Read").build();

    @Test
    void printsTheRegistrationUrls() {
        ModuleStartupLogger logger = new ModuleStartupLogger(manifest, new OlympusModuleProperties());

        assertThat(logger.lines("http://example-module:8090")).containsExactly(
                "Olympus module 'example' ready",
                "Register in Olympus with base URL: http://example-module:8090",
                "Manifest: http://example-module:8090/.well-known/module-manifest",
                "Gateway path: /api/modules/example/",
                "UI: /api/modules/example/ui/index.html",
                "Platform backup: not supported (module data stays out of the platform backup)");
    }

    @Test
    void printsTheBackupEndpointsWhenDeclared() {
        ModuleManifest withBackup = ModuleManifest.builder("example", "Example", "1.0.0")
                .permission("EXAMPLE_TASK_READ", "Read").backup().build();
        ModuleStartupLogger logger = new ModuleStartupLogger(withBackup, new OlympusModuleProperties());

        assertThat(logger.lines("http://example-module:8090")).contains("UI: (none)",
                "Platform backup: /internal/olympus/backup/export | /internal/olympus/backup/import");
    }

    @Test
    void baseUrlPrefersConfigurationThenServiceNameThenHostname() {
        assertThat(ModuleStartupLogger.baseUrl("http://billing-module:8091/", "x", "h", 1)).isEqualTo("http://billing-module:8091");
        assertThat(ModuleStartupLogger.baseUrl(null, "example-module", "a1b2c3", 8090)).isEqualTo("http://example-module:8090");
        assertThat(ModuleStartupLogger.baseUrl(" ", null, "a1b2c3", 8090)).isEqualTo("http://a1b2c3:8090");
        assertThat(ModuleStartupLogger.baseUrl(null, null, null, 8090)).isEqualTo("http://localhost:8090");
    }

    @Test
    void detectsLocalhostBaseUrls() {
        assertThat(ModuleStartupLogger.isLocal("http://localhost:8090")).isTrue();
        assertThat(ModuleStartupLogger.isLocal("http://127.0.0.1:8090")).isTrue();
        assertThat(ModuleStartupLogger.isLocal("http://example-module:8090")).isFalse();
    }
}
