package net.bombonato.olympus.core.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.multipart.MultipartFile;

import net.bombonato.olympus.common.audit.AuditEvent;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.TestPrincipals;
import net.bombonato.olympus.core.config.CoreProperties;

class FileServiceTest {

    @TempDir
    Path filesDir;

    private RecordingRepository repository;
    private RecordingAudit audit;
    private FileService service;

    @BeforeEach
    void setUp() {
        repository = new RecordingRepository();
        audit = new RecordingAudit();
        OlympusProperties olympus = new OlympusProperties();
        olympus.setServiceName("core-service");
        CoreProperties core = new CoreProperties();
        core.setFilesDir(filesDir);
        service = new FileService(repository.proxy(), audit, olympus, core);
    }

    @Test
    void uploadStoresSanitizedPathAndIgnoresTheOriginalFilename() throws Exception {
        UUID userId = UUID.randomUUID();
        OlympusPrincipal caller = TestPrincipals.of(userId, "default", false);
        MultipartFile file = new BytesFile("../../evil.png", "image/png; charset=binary", new byte[] {1, 2, 3, 4});

        FileMetaResponse meta = service.upload(caller, file, "user", userId.toString(), true);

        StoredFileEntity row = repository.saved;
        assertEquals(1, repository.saves);
        assertFalse(row.getStoredPath().contains("evil"));
        assertFalse(row.getStoredPath().contains(".."));
        assertTrue(row.getStoredPath().endsWith(".png"));
        assertTrue(row.getStoredPath().startsWith("default/user/" + userId + "/"));
        assertEquals("evil.png", row.getOriginalName());
        assertEquals("image/png", row.getContentType());
        assertEquals(4L, row.getSize());
        assertEquals("evil.png", meta.originalName());
        assertTrue(meta.url().startsWith("/api/core/files/"));
        assertTrue(Files.exists(filesDir.resolve(row.getStoredPath())));
        assertEquals(1, audit.published);
    }

    @Test
    void uploadRejectsTraversalAndMissingPermission() {
        UUID userId = UUID.randomUUID();
        OlympusPrincipal plain = TestPrincipals.of(userId, "default", false);
        OlympusPrincipal uploader = TestPrincipals.of(userId, "default", false, CorePermission.FILE_UPLOAD.name());
        MultipartFile file = new BytesFile("note.txt", "text/plain", new byte[] {1});

        assertThrows(ApiException.class, () -> service.upload(uploader, file, "../etc", "1", false));
        assertThrows(ApiException.class, () -> service.upload(plain, file, "project", "p1", false));
        assertEquals(0, repository.saves);
        assertEquals(0, audit.published);
    }

    @Test
    void uploadAllowsExplicitPermission() {
        UUID userId = UUID.randomUUID();
        OlympusPrincipal caller = TestPrincipals.of(userId, "default", false, CorePermission.FILE_UPLOAD.name());
        MultipartFile file = new BytesFile("note.txt", "text/plain", new byte[] {9});

        FileMetaResponse meta = service.upload(caller, file, "project", "alpha", false);

        assertEquals("project", meta.entity());
        assertEquals("text/plain", meta.contentType());
        assertEquals(1, audit.published);
    }

    private static final class RecordingAudit implements AuditPublisher {
        private int published;

        @Override
        public void publish(AuditEvent event) {
            published++;
        }
    }

    private static final class RecordingRepository {
        private int saves;
        private StoredFileEntity saved;

        private StoredFileRepository proxy() {
            return (StoredFileRepository) Proxy.newProxyInstance(
                    StoredFileRepository.class.getClassLoader(),
                    new Class<?>[] {StoredFileRepository.class},
                    (proxy, method, args) -> {
                        if ("save".equals(method.getName()) && args != null && args.length == 1
                                && args[0] instanceof StoredFileEntity entity) {
                            saves++;
                            saved = entity;
                            return entity;
                        }
                        return defaultValue(method.getReturnType());
                    });
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type.equals(boolean.class)) {
            return false;
        }
        if (type.equals(int.class)) {
            return 0;
        }
        if (type.equals(long.class)) {
            return 0L;
        }
        if (type.equals(List.class)) {
            return List.of();
        }
        if (type.equals(Optional.class)) {
            return Optional.empty();
        }
        return null;
    }

    private record BytesFile(String filename, String contentType, byte[] bytes) implements MultipartFile {
        @Override
        public String getName() {
            return "file";
        }

        @Override
        public String getOriginalFilename() {
            return filename;
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public boolean isEmpty() {
            return bytes.length == 0;
        }

        @Override
        public long getSize() {
            return bytes.length;
        }

        @Override
        public byte[] getBytes() {
            return bytes.clone();
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(File dest) throws IOException {
            Files.write(dest.toPath(), bytes);
        }
    }
}
