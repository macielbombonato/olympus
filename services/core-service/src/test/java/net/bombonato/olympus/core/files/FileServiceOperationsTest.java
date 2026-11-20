package net.bombonato.olympus.core.files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.CorePermission;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.TestPrincipals;
import net.bombonato.olympus.core.config.CoreProperties;

class FileServiceOperationsTest {

    @TempDir
    Path filesDir;

    private final StoredFileRepository repository = mock(StoredFileRepository.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final UUID ownerId = UUID.randomUUID();
    private final OlympusPrincipal owner = TestPrincipals.of(ownerId, "acme", false);
    private final OlympusPrincipal uploader = TestPrincipals.of(UUID.randomUUID(), "acme", false,
            CorePermission.FILE_UPLOAD.name());
    private FileService service;

    @BeforeEach
    void setUp() {
        CoreProperties core = new CoreProperties();
        core.setFilesDir(filesDir);
        service = new FileService(repository, audit, new OlympusProperties(), core);
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void clearSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private StoredFileEntity stored(String tenant, boolean publicRead, UUID uploadedBy) throws IOException {
        StoredFileEntity f = new StoredFileEntity();
        f.setId(UUID.randomUUID());
        f.setTenantKey(tenant);
        f.setEntity("user");
        f.setEntityId(ownerId.toString());
        f.setOriginalName("a.png");
        f.setStoredPath(tenant + "/user/" + ownerId + "/" + f.getId() + ".png");
        f.setContentType("image/png");
        f.setSize(3);
        f.setPublicRead(publicRead);
        f.setUploadedBy(uploadedBy);
        f.setCreatedAt(Instant.now());
        Path p = filesDir.resolve(f.getStoredPath());
        Files.createDirectories(p.getParent());
        Files.write(p, new byte[] {1, 2, 3});
        when(repository.findById(f.getId())).thenReturn(Optional.of(f));
        return f;
    }

    @Test
    void uploadGuards() {
        MockMultipartFile empty = new MockMultipartFile("file", "a.png", "image/png", new byte[0]);
        assertThatThrownBy(() -> service.upload(null, empty, "user", ownerId.toString(), false))
                .hasMessageContaining("Authentication");
        assertThatThrownBy(() -> service.upload(owner, null, "user", ownerId.toString(), false))
                .hasMessageContaining("file is required");
        assertThatThrownBy(() -> service.upload(owner, empty, "user", ownerId.toString(), false))
                .hasMessageContaining("file is required");
    }

    @Test
    void uploadIoFailureCleansUpAnd500() {
        MockMultipartFile broken = new MockMultipartFile("file", "a.png", "image/png", new byte[] {1}) {
            @Override
            public InputStream getInputStream() throws IOException {
                throw new IOException("disk gone");
            }
        };
        assertThatThrownBy(() -> service.upload(owner, broken, "user", ownerId.toString(), true))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR));
    }

    @Test
    void uploadRuntimeFailureRemovesTheWrittenFile() throws IOException {
        when(repository.save(any())).thenThrow(new IllegalStateException("db down"));
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", new byte[] {1, 2});

        assertThatThrownBy(() -> service.upload(owner, file, "user", ownerId.toString(), true))
                .hasMessageContaining("db down");
        try (var walk = Files.walk(filesDir)) {
            assertThat(walk.filter(Files::isRegularFile).toList()).isEmpty();
        }
    }

    @Test
    void listAndGetStayInsideTheTenant() throws IOException {
        StoredFileEntity mine = stored("acme", false, ownerId);
        StoredFileEntity foreign = stored("other", false, ownerId);
        when(repository.findByTenantKeyAndEntityAndEntityIdOrderByCreatedAtDesc("acme", "user", ownerId.toString()))
                .thenReturn(List.of(mine));

        assertThat(service.list(owner, "user", ownerId.toString())).hasSize(1);
        assertThat(service.get(owner, mine.getId()).url()).endsWith("/" + mine.getId() + "/content");
        assertThatThrownBy(() -> service.get(owner, foreign.getId())).hasMessageContaining("not found");
        assertThatThrownBy(() -> service.get(owner, UUID.randomUUID())).hasMessageContaining("not found");
        assertThatThrownBy(() -> service.list(null, "user", "x")).hasMessageContaining("Authentication");
        assertThatThrownBy(() -> service.list(owner, "../x", "x")).hasMessageContaining("Invalid entity");
    }

    @Test
    void openFollowsTheReadPolicy() throws IOException {
        StoredFileEntity open = stored("other", true, ownerId);
        StoredFileEntity priv = stored("acme", false, ownerId);
        StoredFileEntity foreign = stored("other", false, ownerId);

        assertThat(service.open(null, open.getId()).publicRead()).isTrue();
        assertThat(service.open(owner, priv.getId()).path()).exists();
        assertThatThrownBy(() -> service.open(null, priv.getId())).hasMessageContaining("Authentication");
        assertThatThrownBy(() -> service.open(owner, foreign.getId())).hasMessageContaining("not found");
        assertThatThrownBy(() -> service.open(owner, UUID.randomUUID())).hasMessageContaining("not found");
    }

    @Test
    void deleteByUploaderRemovesImmediatelyOutsideATransaction() throws IOException {
        StoredFileEntity f = stored("acme", false, ownerId);
        Path p = filesDir.resolve(f.getStoredPath());

        service.delete(owner, f.getId());

        verify(repository).delete(f);
        assertThat(p).doesNotExist();
    }

    @Test
    void deleteInsideATransactionWaitsForCommit() throws IOException {
        StoredFileEntity f = stored("acme", false, UUID.randomUUID());
        Path p = filesDir.resolve(f.getStoredPath());
        TransactionSynchronizationManager.initSynchronization();

        service.delete(uploader, f.getId());

        assertThat(p).exists();
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        assertThat(p).doesNotExist();
    }

    @Test
    void deleteByStrangerIsForbidden() throws IOException {
        StoredFileEntity f = stored("acme", false, UUID.randomUUID());
        assertThatThrownBy(() -> service.delete(owner, f.getId())).hasMessageContaining("not allowed");
    }
}
