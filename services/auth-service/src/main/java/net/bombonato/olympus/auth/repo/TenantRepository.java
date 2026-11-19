package net.bombonato.olympus.auth.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;

public interface TenantRepository extends JpaRepository<Tenant, UUID> {

    Optional<Tenant> findByKey(String key);

    boolean existsByKeyAndIdNot(String key, UUID id);

    List<Tenant> findAllByStatusOrderByNameAsc(RecordStatus status);

    @Query("""
            select t from Tenant t
            where :q is null or lower(t.name) like :q or lower(t.key) like :q
            """)
    Page<Tenant> search(@Param("q") String q, Pageable pageable);
}
