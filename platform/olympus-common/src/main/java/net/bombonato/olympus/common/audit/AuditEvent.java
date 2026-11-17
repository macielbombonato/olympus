package net.bombonato.olympus.common.audit;

import java.time.Instant;

/** Audit trail entry published by services to core-service ({@code POST /internal/audit}). */
public record AuditEvent(
        String service,
        String entity,
        String entityId,
        String action,
        String tenantKey,
        String actorId,
        String actorUsername,
        String details,
        Instant occurredAt) {
}
