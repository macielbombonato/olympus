package net.bombonato.olympus.core.audit;

import java.time.Instant;

public record AuditEventView(
        Long id,
        String service,
        String entity,
        String entityId,
        String action,
        String tenantKey,
        String actorId,
        String actorUsername,
        String details,
        Instant occurredAt) {

    public static AuditEventView from(AuditEventEntity entity) {
        return new AuditEventView(
                entity.getId(),
                entity.getService(),
                entity.getEntity(),
                entity.getEntityId(),
                entity.getAction(),
                entity.getTenantKey(),
                entity.getActorId(),
                entity.getActorUsername(),
                entity.getDetails(),
                entity.getOccurredAt());
    }
}
