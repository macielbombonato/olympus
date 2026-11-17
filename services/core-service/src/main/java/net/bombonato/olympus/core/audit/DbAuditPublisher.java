package net.bombonato.olympus.core.audit;

import org.springframework.stereotype.Component;

import net.bombonato.olympus.common.audit.AuditEvent;
import net.bombonato.olympus.common.audit.AuditPublisher;

/**
 * Local audit sink. Defining this bean suppresses the HTTP publisher from olympus-common,
 * so core-service writes events straight into its own database.
 */
@Component
public class DbAuditPublisher implements AuditPublisher {

    private final AuditStore store;

    public DbAuditPublisher(AuditStore store) {
        this.store = store;
    }

    @Override
    public void publish(AuditEvent event) {
        store.save(event);
    }
}
