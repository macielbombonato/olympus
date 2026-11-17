package net.bombonato.olympus.registry.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ModuleRepository extends JpaRepository<ModuleEntity, UUID> {

    @EntityGraph(attributePaths = "permissions")
    @Query("select distinct m from ModuleEntity m order by m.name")
    List<ModuleEntity> findAllWithPermissions();

    @EntityGraph(attributePaths = "permissions")
    @Query("select distinct m from ModuleEntity m where m.enabled = true order by m.name")
    List<ModuleEntity> findEnabledWithPermissions();

    @EntityGraph(attributePaths = "permissions")
    @Query("select m from ModuleEntity m where m.id = :id")
    Optional<ModuleEntity> findWithPermissions(@Param("id") UUID id);

    Optional<ModuleEntity> findByModuleKey(String moduleKey);

    Optional<ModuleEntity> findByRoutePrefix(String routePrefix);

    /** Health-only update so a background check never overwrites concurrent configuration edits. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update ModuleEntity m set m.healthStatus = :status, m.lastHealthCheckAt = :at, m.lastHealthError = :error"
            + " where m.id = :id")
    int updateHealth(@Param("id") UUID id, @Param("status") HealthStatus status, @Param("at") Instant at,
            @Param("error") String error);
}
