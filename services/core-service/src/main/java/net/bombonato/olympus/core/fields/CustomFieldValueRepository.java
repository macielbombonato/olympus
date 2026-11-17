package net.bombonato.olympus.core.fields;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomFieldValueRepository extends JpaRepository<CustomFieldValueEntity, UUID> {

    List<CustomFieldValueEntity> findByUserIdAndField_TenantKey(UUID userId, String tenantKey);

    Optional<CustomFieldValueEntity> findByField_IdAndUserId(UUID fieldId, UUID userId);

    void deleteByField_IdAndUserId(UUID fieldId, UUID userId);
}
