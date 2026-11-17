package net.bombonato.olympus.common.audit;

import java.time.Instant;

import net.bombonato.olympus.common.security.CurrentUser;
import net.bombonato.olympus.common.security.OlympusPrincipal;

/** Records audit events. The default implementation ships them to core-service asynchronously. */
public interface AuditPublisher {

    void publish(AuditEvent event);

    /** Convenience: audit an action performed by the current caller. */
    default void record(String service, String entity, Object entityId, String action, String details) {
        OlympusPrincipal p = CurrentUser.find().orElse(null);
        publish(new AuditEvent(service, entity, entityId == null ? null : entityId.toString(), action,
                p == null ? null : p.tenantKey(),
                p == null ? null : p.userId().toString(),
                p == null ? "system" : p.username(),
                details, Instant.now()));
    }
}
