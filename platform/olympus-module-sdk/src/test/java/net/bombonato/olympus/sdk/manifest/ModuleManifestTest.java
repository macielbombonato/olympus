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

    @Test
    void supportsPublicMenuI18nDotKeysAndMerging() {
        ModuleManifest manifest = ModuleManifest.builder("billing", "Billing", "1.0.0")
                .permission("BILLING_READ", "Read")
                .menu("Home", "menu.home", "/home", "home")
                .menu(new ModuleManifest.MenuItem("Invoices", "menu.invoices", "/invoices", "receipt", "BILLING_READ"))
                .i18nMessage("en", "menu.home", "Home")
                .i18nMessages("pt-BR", java.util.Map.of("menu.home", "Início", "menu.invoices", "Faturas"))
                .i18n("en", java.util.Map.of("menu", java.util.Map.of("invoices", "Invoices"), "title", "Billing"))
                .build();

        assertThat(manifest.hasPermission("BILLING_READ")).isTrue();
        assertThat(manifest.hasPermission(null)).isFalse();
        assertThat(manifest.hasI18nKey("en", "menu.home")).isTrue();
        assertThat(manifest.hasI18nKey("pt-BR", "menu.invoices")).isTrue();
        assertThat(manifest.hasI18nKey("en", "menu")).isFalse();
        assertThat(manifest.hasI18nKey("fr", "menu.home")).isFalse();
        assertThat(manifest.hasI18nKey(null, "menu.home")).isFalse();
        assertThat(manifest.hasI18nKey("en", " ")).isFalse();
        assertThat(manifest.menu()).hasSize(2);
        assertThat(manifest.menu().get(0).permission()).isNull();

        assertThatThrownBy(() -> ModuleManifest.builder("billing", "Billing", "1.0.0")
                .permission("BILLING_READ", "Read")
                .i18nMessage("en", "menu", "leaf")
                .i18nMessage("en", "menu.home", "Home"))
                .hasMessageContaining("i18n key conflict");

        assertThatThrownBy(() -> ModuleManifest.builder("billing", "Billing", "1.0.0")
                .permission("BILLING_READ", "Read")
                .i18nMessage("en", "menu.home", "Home")
                .i18nMessage("en", "menu", "leaf"))
                .hasMessageContaining("i18n key conflict");

        assertThatThrownBy(() -> ModuleManifest.builder("billing", "Billing", "1.0.0")
                .permission("BILLING_READ", "Read")
                .i18nMessage("en", "menu..home", "Home"))
                .hasMessageContaining("empty segment");
    }
}
