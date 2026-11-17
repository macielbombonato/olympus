package net.bombonato.olympus.auth.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import net.bombonato.olympus.auth.domain.AppUser;

public interface UserRepository extends JpaRepository<AppUser, UUID> {

    Optional<AppUser> findByUsername(String username);

    Optional<AppUser> findByEmail(String email);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    boolean existsByEmailAndIdNot(String email, UUID id);

    long countByTenantId(UUID tenantId);

    @Query("""
            select u from AppUser u
            where (:tenantId is null or u.tenant.id = :tenantId)
              and (:q is null or lower(u.username) like :q or lower(u.email) like :q or lower(u.name) like :q)
            """)
    Page<AppUser> search(@Param("tenantId") UUID tenantId, @Param("q") String q, Pageable pageable);

    @Query("select count(u) from AppUser u join u.groups g where g.id = :groupId")
    long countMembers(@Param("groupId") UUID groupId);

    @Query("select u from AppUser u join u.groups g where g.id = :groupId order by u.username asc")
    List<AppUser> findMembers(@Param("groupId") UUID groupId);
}
