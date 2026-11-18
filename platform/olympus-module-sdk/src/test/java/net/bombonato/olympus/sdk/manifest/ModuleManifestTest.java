package net.bombonato.olympus.sdk.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ModuleManifestTest {

    @Test
    void appliesPlatformDefaults() {
        ModuleManifest manifest = ModuleManifest.builder("billing-pro", "Billing", "2.0.0")
                .ui("receipt")
                .permission("BILLING_PRO_INVOICE_READ", "Read invoices")
                .build();

        assertThat(manifest.routePrefix()).isEqualTo("billing-pro");
        assertThat(manifest.healthPath()).isEqualTo("/actuator/health");
        assertThat(manifest.ui().url()).isEqualTo("/api/modules/billing-pro/ui/index.html");
        assertThat(manifest.publicPaths()).containsExactly("/ui/**", "/.well-known/**", "/actuator/health");
        assertThat(manifest.gatewayPath()).isEqualTo("/api/modules/billing-pro/");
    }

    @Test
    void rejectsPermissionsOutsideTheModulePrefix() {
        assertThatThrownBy(() -> ModuleManifest.builder("billing", "Billing", "1").permission("USER_LIST", "x").build())
                .hasMessageContaining("start with BILLING_");
    }

    @Test
    void rejectsMenusWithUndeclaredPermissions() {
        assertThatThrownBy(() -> ModuleManifest.builder("billing", "Billing", "1")
                .permission("BILLING_READ", "Read")
                .menu("X", "menu.x", "x", "x", "BILLING_WRITE")
                .build()).hasMessageContaining("undeclared permission BILLING_WRITE");
    }

    @Test
    void rejectsBadKeysAndModulesWithoutPermissions() {
        assertThatThrownBy(() -> ModuleManifest.builder("Billing", "Billing", "1").permission("BILLING_READ", "r").build())
                .hasMessageContaining("key must match");
        assertThatThrownBy(() -> ModuleManifest.builder("billing", "Billing", "1").build())
                .hasMessageContaining("at least one permission");
    }
}
