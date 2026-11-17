package net.bombonato.olympus.core.audit;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.bombonato.olympus.common.audit.AuditEvent;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.common.web.PageResponse;
import net.bombonato.olympus.core.Strings;

@Service
public class AuditStore {

    static final int MAX_PAGE_SIZE = 100;
    static final int DEFAULT_PAGE_SIZE = 20;

    private final AuditEventRepository repository;

    public AuditStore(AuditEventRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public AuditEventView save(AuditEvent event) {
        if (event == null || isBlank(event.service()) || isBlank(event.entity()) || isBlank(event.action())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "service, entity and action are required");
        }
        AuditEventEntity row = new AuditEventEntity();
        row.setService(event.service().trim());
        row.setEntity(event.entity().trim());
        row.setEntityId(event.entityId());
        row.setAction(event.action().trim());
        row.setTenantKey(event.tenantKey());
        row.setActorId(event.actorId());
        row.setActorUsername(event.actorUsername());
        row.setDetails(event.details());
        row.setOccurredAt(event.occurredAt() == null ? Instant.now() : event.occurredAt());
        return AuditEventView.from(repository.save(row));
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditEventView> search(
            OlympusPrincipal user, int page, int size, String q, String entity, String action, String tenant) {
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        AuditVisibility scope = AuditVisibility.of(user, tenant);
        if (scope.matchNone()) {
            return new PageResponse<>(List.of(), safePage, safeSize, 0, 0);
        }
        var pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "occurredAt"));
        var result = repository.search(
                Strings.likeTerm(q),
                Strings.emptyIfBlank(entity),
                Strings.emptyIfBlank(action),
                scope.tenantFilter(),
                pageable);
        return PageResponse.of(result, AuditEventView::from);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
