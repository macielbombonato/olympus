package net.bombonato.olympus.core.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.bombonato.olympus.common.web.ApiException;

class FileStoragePathsTest {

    @Test
    void relativePathUsesUuidAndContentExtensionOnly() {
        UUID id = UUID.fromString("11111111-1111-1111-1111-111111111111");
        String relative = FileStoragePaths.relative("default", "user", id.toString(), id, ".png");
        assertEquals("default/user/" + id + "/" + id + ".png", relative);
        assertFalse(relative.contains("evil"));
        assertFalse(relative.contains(".."));
    }

    @Test
    void rejectsTraversalSegments() {
        UUID id = UUID.randomUUID();
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "../etc", "1", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "a/b", "1", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "..", "1", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "ok", "..\\windows", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("..", "ok", "1", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("a/../../b", "ok", "1", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "a".repeat(65), "1", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "", "1", id, ".bin"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "ok", "1", id, ".PNG"));
        assertThrows(ApiException.class, () -> FileStoragePaths.relative("default", "ok", "1", id, "png"));
    }

    @Test
    void resolveStoredStaysInsideTheRoot(@TempDir Path dir) {
        UUID id = UUID.randomUUID();
        String relative = FileStoragePaths.relative("acme", "project", "p1", id, ".pdf");
        Path resolved = FileStoragePaths.resolveStored(dir, relative);
        assertTrue(resolved.startsWith(dir.toAbsolutePath().normalize()));
        assertEquals(id + ".pdf", resolved.getFileName().toString());

        assertThrows(ApiException.class, () -> FileStoragePaths.resolveStored(dir, "../secret"));
        assertThrows(ApiException.class, () -> FileStoragePaths.resolveStored(dir, "a/../../secret"));
        assertThrows(ApiException.class, () -> FileStoragePaths.resolveStored(dir, "/etc/passwd"));
    }

    @Test
    void originalNameDropsDirectoriesAndControlCharacters() {
        assertEquals("evil.png", FileStoragePaths.originalName("../../evil.png"));
        assertEquals("evil.png", FileStoragePaths.originalName("C:\\fakepath\\evil.png"));
        assertEquals("file", FileStoragePaths.originalName(".."));
        assertEquals("file", FileStoragePaths.originalName(null));
        String header = FileStoragePaths.inlineDisposition("relatório \"x\".pdf\r\n");
        assertTrue(header.startsWith("inline; filename*=UTF-8''"));
        assertFalse(header.contains("\r"));
        assertFalse(header.contains("\n"));
        assertFalse(header.contains("\""));
        assertTrue(header.contains("%"));
    }
}
