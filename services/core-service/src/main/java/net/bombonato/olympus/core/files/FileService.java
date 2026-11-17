package net.bombonato.olympus.core.files;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.config.CoreProperties;

@Service
public class FileService {

    private static final Logger log = LoggerFactory.getLogger(FileService.class);

    private final StoredFileRepository repository;
    private final AuditPublisher audit;
    private final OlympusProperties olympus;
    private final CoreProperties core;

    public FileService(
            StoredFileRepository repository,
            AuditPublisher audit,
            OlympusProperties olympus,
            CoreProperties core) {
        this.repository = repository;
        this.audit = audit;
        this.olympus = olympus;
        this.core = core;
    }

    @Transactional
    public FileMetaResponse upload(OlympusPrincipal caller, MultipartFile file, String entity, String entityId, boolean publicRead) {
        if (caller == null) {
            throw ApiException.unauthorized("Authentication required");
        }
        if (!FileAccessPolicy.canUpload(caller, entity, entityId)) {
            throw ApiException.forbidden("File upload is not allowed");
        }
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("file is required");
        }
        String contentType = FileContentTypes.sanitize(file.getContentType());
        String extension = FileContentTypes.extension(contentType);
        UUID id = UUID.randomUUID();
        String relative = FileStoragePaths.relative(caller.tenantKey(), entity, entityId, id, extension);
        Path path = FileStoragePaths.resolveStored(core.getFilesDir(), relative);
        try {
            Files.createDirectories(path.getParent());
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, path, StandardCopyOption.REPLACE_EXISTING);
            }
            long size = Files.size(path);
            StoredFileEntity row = new StoredFileEntity();
            row.setId(id);
            row.setTenantKey(caller.tenantKey());
            row.setEntity(FileStoragePaths.segment(entity, "entity"));
            row.setEntityId(FileStoragePaths.segment(entityId, "entityId"));
            row.setOriginalName(FileStoragePaths.originalName(file.getOriginalFilename()));
            row.setStoredPath(relative);
            row.setContentType(contentType);
            row.setSize(size);
            row.setPublicRead(publicRead);
            row.setUploadedBy(caller.userId());
            row.setCreatedAt(Instant.now());
            StoredFileEntity saved = repository.save(row);
            audit.record(olympus.getServiceName(), "file", saved.getId(), "CREATE",
                    saved.getOriginalName() + " (" + saved.getContentType() + ", " + saved.getSize() + " bytes)");
            return FileMetaResponse.from(saved);
        } catch (IOException ex) {
            deleteQuietly(path);
            log.warn("Could not store file {}: {}", id, ex.toString());
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store file");
        } catch (RuntimeException ex) {
            deleteQuietly(path);
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public List<FileMetaResponse> list(OlympusPrincipal caller, String entity, String entityId) {
        requireCaller(caller);
        String safeEntity = FileStoragePaths.segment(entity, "entity");
        String safeEntityId = FileStoragePaths.segment(entityId, "entityId");
        return repository.findByTenantKeyAndEntityAndEntityIdOrderByCreatedAtDesc(caller.tenantKey(), safeEntity, safeEntityId)
                .stream()
                .map(FileMetaResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public FileMetaResponse get(OlympusPrincipal caller, UUID id) {
        return FileMetaResponse.from(requireSameTenant(caller, id));
    }

    @Transactional(readOnly = true)
    public StoredFileContent open(OlympusPrincipal caller, UUID id) {
        StoredFileEntity file = repository.findById(id).orElseThrow(() -> ApiException.notFound("File"));
        FileAccessPolicy.Decision decision = FileAccessPolicy.read(caller, file.getTenantKey(), file.isPublicRead());
        ApiException error = switch (decision) {
            case ALLOW -> null;
            case AUTH_REQUIRED -> ApiException.unauthorized("Authentication required");
            case HIDDEN -> ApiException.notFound("File");
        };
        if (error != null) {
            throw error;
        }
        Path path = FileStoragePaths.resolveStored(core.getFilesDir(), file.getStoredPath());
        return new StoredFileContent(path, file.getContentType(), file.getOriginalName(), file.isPublicRead(), file.getSize());
    }

    @Transactional
    public void delete(OlympusPrincipal caller, UUID id) {
        StoredFileEntity file = requireSameTenant(caller, id);
        if (!FileAccessPolicy.canDelete(caller, file.getUploadedBy())) {
            throw ApiException.forbidden("File delete is not allowed");
        }
        Path path = FileStoragePaths.resolveStored(core.getFilesDir(), file.getStoredPath());
        repository.delete(file);
        audit.record(olympus.getServiceName(), "file", file.getId(), "DELETE", file.getOriginalName());
        deleteAfterCommit(path, file.getId());
    }

    private StoredFileEntity requireSameTenant(OlympusPrincipal caller, UUID id) {
        requireCaller(caller);
        StoredFileEntity file = repository.findById(id).orElseThrow(() -> ApiException.notFound("File"));
        if (!FileAccessPolicy.sameTenant(caller, file.getTenantKey())) {
            throw ApiException.notFound("File");
        }
        return file;
    }

    private static void requireCaller(OlympusPrincipal caller) {
        if (caller == null) {
            throw ApiException.unauthorized("Authentication required");
        }
    }

    private static void deleteAfterCommit(Path path, UUID id) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteQuietly(path, id);
                }
            });
        } else {
            deleteQuietly(path, id);
        }
    }

    private static void deleteQuietly(Path path) {
        deleteQuietly(path, null);
    }

    private static void deleteQuietly(Path path, UUID id) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn("Could not delete stored file {}: {}", id, ex.toString());
        }
    }
}
