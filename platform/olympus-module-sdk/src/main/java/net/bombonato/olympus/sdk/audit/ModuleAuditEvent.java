package net.bombonato.olympus.sdk.audit;

import java.time.Instant;
import java.util.UUID;

/** Audit trail event emitted inside an Olympus module, scoped to a single tenant. */
public record ModuleAuditEvent(
        String service,
        String entity,
        String entityId,
        String action,
        UUID tenantId,
        String tenantKey,
        String actorId,
        String actorUsername,
        String details,
        Instant occurredAt) {
}
