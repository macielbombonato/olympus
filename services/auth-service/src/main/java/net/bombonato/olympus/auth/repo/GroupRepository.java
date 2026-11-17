package net.bombonato.olympus.auth.repo;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import net.bombonato.olympus.auth.domain.PermissionGroup;

public interface GroupRepository extends JpaRepository<PermissionGroup, UUID> {

    Optional<PermissionGroup> findByName(String name);

    boolean existsByNameAndIdNot(String name, UUID id);

    List<PermissionGroup> findByIdIn(Collection<UUID> ids);

    List<PermissionGroup> findAllByOrderByNameAsc();

    @Query("""
            select g from PermissionGroup g
            where :q is null or lower(g.name) like :q or lower(g.description) like :q
            """)
    Page<PermissionGroup> search(@Param("q") String q, Pageable pageable);
}
