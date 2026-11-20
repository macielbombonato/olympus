package net.bombonato.olympus.core.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.core.TestPrincipals;

class FileRulesEdgeCasesTest {

    @Test
    void sameTenantAndReadDecisions() {
        OlympusPrincipal caller = TestPrincipals.of(UUID.randomUUID(), "acme", false);
        assertThat(FileAccessPolicy.sameTenant(caller, "acme")).isTrue();
        assertThat(FileAccessPolicy.sameTenant(caller, "other")).isFalse();
        assertThat(FileAccessPolicy.sameTenant(caller, null)).isFalse();
        assertThat(FileAccessPolicy.sameTenant(null, "acme")).isFalse();
        assertThat(FileAccessPolicy.read(caller, null, false)).isEqualTo(FileAccessPolicy.Decision.HIDDEN);
        OlympusPrincipal noId = new OlympusPrincipal(null, "x", null, null, "acme", null, false,
                java.util.Set.of(), java.util.List.of(), null);
        assertThat(FileAccessPolicy.canUpload(noId, "user", "x")).isFalse();
        assertThat(FileAccessPolicy.canUpload(caller, "user", null)).isFalse();
    }

    @Test
    void segmentsAndTenants() {
        assertThatThrownBy(() -> FileStoragePaths.segment(null, "entity")).hasMessageContaining("Invalid entity");
        assertThatThrownBy(() -> FileStoragePaths.tenantSegment(null)).hasMessageContaining("Invalid tenant");
        assertThatThrownBy(() -> FileStoragePaths.tenantSegment("a..b")).hasMessageContaining("Invalid tenant");
        assertThatThrownBy(() -> FileStoragePaths.tenantSegment(".")).hasMessageContaining("Invalid tenant");
        assertThat(FileStoragePaths.tenantSegment("acme.corp")).isEqualTo("acme.corp");
    }

    @Test
    void originalNames() {
        assertThat(FileStoragePaths.originalName(null)).isEqualTo("file");
        assertThat(FileStoragePaths.originalName(" ")).isEqualTo("file");
        assertThat(FileStoragePaths.originalName("dir/..")).isEqualTo("file");
        assertThat(FileStoragePaths.originalName("dir/\u0001")).isEqualTo("file");
        String longName = "a".repeat(300) + ".png";
        assertThat(FileStoragePaths.originalName(longName)).hasSize(255).endsWith(".png");
    }

    @Test
    void relativeAndResolvedPaths(@org.junit.jupiter.api.io.TempDir Path dir) {
        UUID id = UUID.randomUUID();
        assertThat(FileStoragePaths.relative("acme", "user", "u1", id, null)).isEqualTo("acme/user/u1/" + id);
        assertThatThrownBy(() -> FileStoragePaths.relative("acme", "user", "u1", id, ".EXE"))
                .hasMessageContaining("extension");
        assertThatThrownBy(() -> FileStoragePaths.resolveStored(null, "a")).hasMessageContaining("Invalid stored path");
        assertThatThrownBy(() -> FileStoragePaths.resolveStored(dir, null)).hasMessageContaining("Invalid stored path");
        assertThatThrownBy(() -> FileStoragePaths.resolveStored(dir, " ")).hasMessageContaining("Invalid stored path");
        assertThatThrownBy(() -> FileStoragePaths.resolveStored(dir, "a\0b")).hasMessageContaining("Invalid stored path");
        assertThatThrownBy(() -> FileStoragePaths.resolveStored(dir, ".")).hasMessageContaining("Invalid stored path");
        assertThatThrownBy(() -> FileStoragePaths.resolveStored(dir, "../x")).hasMessageContaining("Invalid stored path");
        assertThat(FileStoragePaths.inlineDisposition("relatório final.pdf"))
                .isEqualTo("inline; filename*=UTF-8''relat%C3%B3rio%20final%2Epdf");
    }

    @Test
    void jpegAliasesAreNormalized() {
        assertThat(FileContentTypes.sanitize("image/pjpeg")).isEqualTo("image/jpeg");
        assertThat(FileContentTypes.sanitize("image/jpg")).isEqualTo("image/jpeg");
    }
}
