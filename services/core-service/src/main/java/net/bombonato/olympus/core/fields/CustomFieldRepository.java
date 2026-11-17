package net.bombonato.olympus.core.fields;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomFieldRepository extends JpaRepository<CustomFieldEntity, UUID> {

    List<CustomFieldEntity> findByTenantKeyOrderBySortOrderAscNameAsc(String tenantKey);

    Optional<CustomFieldEntity> findByIdAndTenantKey(UUID id, String tenantKey);

    boolean existsByTenantKeyAndName(String tenantKey, String name);

    boolean existsByTenantKeyAndNameAndIdNot(String tenantKey, String name, UUID id);
}
