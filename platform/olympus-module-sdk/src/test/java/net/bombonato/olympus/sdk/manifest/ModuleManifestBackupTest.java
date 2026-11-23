package net.bombonato.olympus.sdk.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class ModuleManifestBackupTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ModuleManifest.Builder valid() {
        return ModuleManifest.builder("billing", "Billing", "1").permission("BILLING_READ", "Read");
    }

    @Test
    void modulesWithoutCapabilitiesKeepThePreviousShape() throws Exception {
        ModuleManifest manifest = valid().build();

        assertThat(manifest.capabilities()).isEmpty();
        assertThat(manifest.backup()).isNull();
        assertThat(manifest.supportsBackup()).isFalse();
        assertThat(manifest.hasCapability(null)).isFalse();

        JsonNode json = JSON.valueToTree(manifest);
        assertThat(json.has("backup")).isFalse();
        assertThat(json.get("capabilities").isEmpty()).isTrue();
    }

    @Test
    void legacyConstructorStillCompiles() {
        ModuleManifest manifest = new ModuleManifest("billing", "Billing", "1", null, "billing", "/actuator/health",
                null, List.of(), List.of(new ModuleManifest.Permission("BILLING_READ", "Read")), List.of(), Map.of());

        assertThat(manifest.capabilities()).isEmpty();
        assertThat(manifest.backup()).isNull();
        assertThat(manifest.supportsBackup()).isFalse();
    }

    @Test
    void backupWithDefaultPathsIsSerializedForTheRegistry() throws Exception {
        ModuleManifest manifest = valid().backup().build();

        assertThat(manifest.supportsBackup()).isTrue();
        assertThat(manifest.capabilities()).containsExactly(ModuleManifest.CAPABILITY_BACKUP);
        assertThat(manifest.backup().exportPath()).isEqualTo(ModuleManifest.DEFAULT_BACKUP_EXPORT_PATH);
        assertThat(manifest.backup().importPath()).isEqualTo(ModuleManifest.DEFAULT_BACKUP_IMPORT_PATH);

        JsonNode json = JSON.valueToTree(manifest);
        assertThat(json.get("capabilities").get(0).asText()).isEqualTo("backup");
        assertThat(json.get("backup").get("exportPath").asText()).isEqualTo("/internal/olympus/backup/export");
        assertThat(json.get("backup").get("importPath").asText()).isEqualTo("/internal/olympus/backup/import");
    }

    @Test
    void capabilityAloneImpliesTheDefaultBackupPaths() {
        ModuleManifest manifest = valid().capability("backup").capability("reports").capability("backup").build();

        assertThat(manifest.capabilities()).containsExactly("backup", "reports");
        assertThat(manifest.hasCapability("reports")).isTrue();
        assertThat(manifest.supportsBackup()).isTrue();
        assertThat(manifest.backup().exportPath()).isEqualTo(ModuleManifest.DEFAULT_BACKUP_EXPORT_PATH);
    }

    @Test
    void otherCapabilitiesDoNotEnableBackup() {
        ModuleManifest manifest = valid().capability("reports").build();

        assertThat(manifest.backup()).isNull();
        assertThat(manifest.supportsBackup()).isFalse();
    }

    @Test
    void customBackupPathsUnderInternal() {
        ModuleManifest manifest = valid().backup("/internal/billing/dump", "/internal/billing/load").build();

        assertThat(manifest.backup()).isEqualTo(new ModuleManifest.Backup("/internal/billing/dump", "/internal/billing/load"));
        assertThat(manifest.capabilities()).containsExactly("backup");
    }

    @Test
    void rejectsInvalidCapabilitiesAndBackupPaths() {
        assertThatThrownBy(() -> valid().capability("Backup")).hasMessageContaining("capability 'Backup'");
        assertThatThrownBy(() -> valid().capability(null)).hasMessageContaining("capability 'null'");
        assertThatThrownBy(() -> valid().backup("/api/export", "/internal/x/import").build())
                .hasMessageContaining("backup path '/api/export'");
        assertThatThrownBy(() -> valid().backup("/internal/x/export", null).build())
                .hasMessageContaining("backup path 'null'");
        assertThatThrownBy(() -> valid().backup("/internal/../export", "/internal/x/import").build())
                .hasMessageContaining("backup path '/internal/../export'");
        assertThatThrownBy(() -> valid().backup("/internal/x/same", "/internal/x/same").build())
                .hasMessageContaining("must differ");
    }

    @Test
    void rejectsBackupPathsLeftPublic() {
        assertThatThrownBy(() -> valid().publicPaths(List.of("/internal/**")).backup().build())
                .hasMessageContaining("must not be covered by publicPaths");
        assertThatThrownBy(() -> valid().publicPaths(List.of("/**")).backup().build())
                .hasMessageContaining("must not be covered by publicPaths");
    }
}
