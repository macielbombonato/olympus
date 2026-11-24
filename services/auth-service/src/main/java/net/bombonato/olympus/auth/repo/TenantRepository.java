package net.bombonato.olympus.auth.repo;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import net.bombonato.olympus.auth.domain.Tenant;

/** Listings load every tenant and order them as a tree in memory ({@code TenantHierarchy}). */
public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    Optional<Tenant> findByKey(String key);

    boolean existsByKeyAndIdNot(String key, UUID id);
}
