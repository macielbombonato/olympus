package net.bombonato.olympus.registry.deploy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ModuleDeploymentRepository extends JpaRepository<ModuleDeploymentEntity, UUID> {

    Optional<ModuleDeploymentEntity> findBySlug(String slug);

    List<ModuleDeploymentEntity> findAllByOrderBySlugAsc();
}
