package net.bombonato.olympus.sdk.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ModuleManifestValidationTest {

    private static ModuleManifest.Builder valid() {
        return ModuleManifest.builder("billing", "Billing", "1").permission("BILLING_READ", "Read");
    }

    @Test
    void customRoutePrefixHealthAndPublicPaths() {
        ModuleManifest m = valid().routePrefix("bill").healthPath("/health").publicPaths(List.of("/open/**"))
                .description("Invoices").ui("receipt").menu("Invoices", "menu.invoices", "/", "receipt", null)
                .i18n("en", Map.of("menu.invoices", "Invoices")).build();

        assertThat(m.routePrefix()).isEqualTo("bill");
        assertThat(m.healthPath()).isEqualTo("/health");
        assertThat(m.publicPaths()).containsExactly("/open/**");
        assertThat(m.ui().url()).isEqualTo("/api/modules/bill/ui/index.html");
        assertThat(m.gatewayPath()).isEqualTo("/api/modules/bill/");
        assertThat(m.permissionKeys()).containsExactly("BILLING_READ");
    }

    @Test
    void rejectsInvalidFields() {
        assertThatThrownBy(() -> valid().routePrefix("Bad Prefix").build()).hasMessageContaining("routePrefix");
        assertThatThrownBy(() -> ModuleManifest.builder("billing", " ", "1").permission("BILLING_READ", "r").build())
                .hasMessageContaining("name is required");
        assertThatThrownBy(() -> ModuleManifest.builder("billing", null, "1").permission("BILLING_READ", "r").build())
                .hasMessageContaining("name is required");
        assertThatThrownBy(() -> valid().healthPath("health").build()).hasMessageContaining("healthPath");
        assertThatThrownBy(() -> valid().healthPath(null).build()).hasMessageContaining("healthPath");
        assertThatThrownBy(() -> valid().permission(null, "x").build()).hasMessageContaining("permission 'null'");
        assertThatThrownBy(() -> valid().permission("billing_lower", "x").build()).hasMessageContaining("must match");
        assertThatThrownBy(() -> ModuleManifest.builder(null, "B", "1").routePrefix("b").permission("B_READ", "r")
                .build()).isInstanceOf(RuntimeException.class);
    }
}
