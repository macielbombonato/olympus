package net.bombonato.olympus.core.files;

import java.time.Instant;
import java.util.UUID;

public record FileMetaResponse(
        UUID id,
        String tenantKey,
        String entity,
        String entityId,
        String originalName,
        String contentType,
        long size,
        boolean publicRead,
        String url,
        UUID uploadedBy,
        Instant createdAt) {

    public static FileMetaResponse from(StoredFileEntity file) {
        return new FileMetaResponse(
                file.getId(),
                file.getTenantKey(),
                file.getEntity(),
                file.getEntityId(),
                file.getOriginalName(),
                file.getContentType(),
                file.getSize(),
                file.isPublicRead(),
                "/api/core/files/" + file.getId() + "/content",
                file.getUploadedBy(),
                file.getCreatedAt());
    }
}
