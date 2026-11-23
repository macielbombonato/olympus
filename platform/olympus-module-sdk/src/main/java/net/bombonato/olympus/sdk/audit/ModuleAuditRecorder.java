package net.bombonato.olympus.sdk.audit;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;

/** Injects the module key from {@link ModuleManifest} so services can call {@code audit.record(...)}. */
public class ModuleAuditRecorder {

    private final String serviceKey;
    private final ModuleAuditPublisher publisher;

    public ModuleAuditRecorder(ModuleManifest manifest, ModuleAuditPublisher publisher) {
        this.serviceKey = manifest.key();
        this.publisher = publisher;
    }

    public void record(String entity, Object entityId, String action, String details) {
        publisher.record(serviceKey, entity, entityId, action, details);
    }

    public String serviceKey() {
        return serviceKey;
    }
}
