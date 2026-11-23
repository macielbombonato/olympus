package net.bombonato.olympus.sdk.audit;

import java.time.Instant;
import java.util.UUID;

import net.bombonato.olympus.sdk.security.CurrentUser;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.tenant.TenantContext;

/**
 * Publishes domain audit events from a module without exposing platform internal keys.
 *
 * <p>The default auto-configured bean ({@link LoggingModuleAuditPublisher}) writes structured log entries scoped to
 * the active tenant. Modules can declare a custom {@link ModuleAuditPublisher} bean to store audit rows in their own
 * database or forward them to an approved sink.
 */
@FunctionalInterface
public interface ModuleAuditPublisher {

    void publish(ModuleAuditEvent event);

    /** Records an event attributed to the current {@link OlympusPrincipal} / {@link TenantContext}. */
    default void record(String service, String entity, Object entityId, String action, String details) {
        OlympusPrincipal principal = CurrentUser.find().orElse(null);
        UUID tenantId = TenantContext.currentTenantId().orElse(principal == null ? null : principal.tenantId());
        publish(new ModuleAuditEvent(
                service,
                entity,
                entityId == null ? null : entityId.toString(),
                action,
                tenantId,
                principal == null ? null : principal.tenantKey(),
                principal == null ? null : principal.userId().toString(),
                principal == null ? "system" : principal.username(),
                details,
                Instant.now()));
    }
}
