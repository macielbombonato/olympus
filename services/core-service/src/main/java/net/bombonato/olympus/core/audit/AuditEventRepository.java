package net.bombonato.olympus.core.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditEventRepository extends JpaRepository<AuditEventEntity, Long> {

    @Query("""
            SELECT e FROM AuditEventEntity e
            WHERE (:tenant = '' OR e.tenantKey = :tenant)
              AND (:entity = '' OR e.entity = :entity)
              AND (:action = '' OR e.action = :action)
              AND (
                    :q = ''
                    OR LOWER(COALESCE(e.actorUsername, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                    OR LOWER(COALESCE(e.entity, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
                    OR LOWER(COALESCE(e.details, '')) LIKE LOWER(CONCAT('%', :q, '%')) ESCAPE '\\'
              )
            """)
    Page<AuditEventEntity> search(
            @Param("q") String q,
            @Param("entity") String entity,
            @Param("action") String action,
            @Param("tenant") String tenant,
            Pageable pageable);
}
