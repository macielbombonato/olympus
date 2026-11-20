package net.bombonato.olympus.core.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.core.TestPrincipals;
import net.bombonato.olympus.core.config.CoreProperties;

/**
 * {@code Files.deleteIfExists} throws when the stored path is a non-empty directory.
 * The service must record the delete and leave the bytes in place instead of failing the request.
 */
class FileDiskCleanupBehaviourTest {

    @TempDir
    Path filesDir;

    private final StoredFileRepository repository = mock(StoredFileRepository.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final UUID ownerId = UUID.randomUUID();
    private final OlympusPrincipal owner = TestPrincipals.of(ownerId, "acme", false);
    private FileService service;

    @BeforeEach
    void setUp() {
        OlympusProperties olympus = new OlympusProperties();
        olympus.setServiceName("core-service");
        CoreProperties core = new CoreProperties();
        core.setFilesDir(filesDir);
        service = new FileService(repository, audit, olympus, core);
    }

    @AfterEach
    void clearSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void immediateDeleteKeepsADirectoryThatCannotBeRemoved() throws IOException {
        StoredFileEntity file = directoryBacked("acme");

        service.delete(owner, file.getId());

        verify(repository).delete(file);
        verify(audit).record(eq("core-service"), eq("file"), eq(file.getId()), eq("DELETE"), eq("a.png"));
        assertThat(filesDir.resolve(file.getStoredPath())).isDirectory();
        assertThat(filesDir.resolve(file.getStoredPath()).resolve("child.bin")).exists();
    }

    @Test
    void committedDeleteAlsoSwallowsADirectoryThatCannotBeRemoved() throws IOException {
        StoredFileEntity file = directoryBacked("acme");
        TransactionSynchronizationManager.initSynchronization();

        service.delete(owner, file.getId());

        Path stored = filesDir.resolve(file.getStoredPath());
        assertThat(stored).isDirectory();
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        assertThat(stored).isDirectory();
        assertThat(stored.resolve("child.bin")).exists();
    }

    private StoredFileEntity directoryBacked(String tenant) throws IOException {
        StoredFileEntity file = new StoredFileEntity();
        file.setId(UUID.randomUUID());
        file.setTenantKey(tenant);
        file.setEntity("user");
        file.setEntityId(ownerId.toString());
        file.setOriginalName("a.png");
        file.setStoredPath(tenant + "/user/" + ownerId + "/" + file.getId());
        file.setContentType("image/png");
        file.setSize(1);
        file.setPublicRead(false);
        file.setUploadedBy(ownerId);
        file.setCreatedAt(Instant.now());
        Path dir = filesDir.resolve(file.getStoredPath());
        Files.createDirectories(dir);
        Files.write(dir.resolve("child.bin"), new byte[] {1});
        when(repository.findById(any())).thenReturn(Optional.of(file));
        return file;
    }
}
