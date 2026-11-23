package net.bombonato.olympus.sdk.audit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Default {@link ModuleAuditPublisher}: emits structured audit logs without leaking secrets or failing requests. */
public class LoggingModuleAuditPublisher implements ModuleAuditPublisher {

    private static final Logger log = LoggerFactory.getLogger(LoggingModuleAuditPublisher.class);

    @Override
    public void publish(ModuleAuditEvent event) {
        if (event == null) {
            return;
        }
        log.info("AUDIT service={} tenant={} tenantId={} actor={} actorId={} entity={} entityId={} action={} details={}",
                safe(event.service()),
                safe(event.tenantKey()),
                event.tenantId(),
                safe(event.actorUsername()),
                safe(event.actorId()),
                safe(event.entity()),
                safe(event.entityId()),
                safe(event.action()),
                safe(event.details()));
    }

    private static String safe(String value) {
        if (value == null) {
            return "-";
        }
        return value.replace('\r', ' ').replace('\n', ' ');
    }
}
