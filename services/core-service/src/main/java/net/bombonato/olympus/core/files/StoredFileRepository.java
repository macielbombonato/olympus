package net.bombonato.olympus.core.files;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StoredFileRepository extends JpaRepository<StoredFileEntity, UUID> {

    List<StoredFileEntity> findByTenantKeyAndEntityAndEntityIdOrderByCreatedAtDesc(
            String tenantKey, String entity, String entityId);
}
