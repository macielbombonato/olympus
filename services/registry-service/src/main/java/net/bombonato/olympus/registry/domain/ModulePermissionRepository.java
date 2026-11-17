package net.bombonato.olympus.registry.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ModulePermissionRepository extends JpaRepository<ModulePermissionEntity, UUID> {

    @Query("select p from ModulePermissionEntity p join fetch p.module where p.permissionKey in :keys")
    List<ModulePermissionEntity> findByKeyIn(@Param("keys") Collection<String> keys);

    @Query("select p from ModulePermissionEntity p join fetch p.module")
    List<ModulePermissionEntity> findAllWithModule();
}
