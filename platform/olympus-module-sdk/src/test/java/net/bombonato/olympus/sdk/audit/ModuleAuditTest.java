package net.bombonato.olympus.sdk.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.testing.PrincipalClaims;
import net.bombonato.olympus.sdk.testing.TenantTestSupport;

class ModuleAuditTest {

    @Test
    void recordsAuthenticatedAndSystemEvents() {
        List<ModuleAuditEvent> captured = new ArrayList<>();
        ModuleManifest manifest = ModuleManifest.builder("billing", "Billing", "1.0.0")
                .permission("BILLING_READ", "Read")
                .build();
        ModuleAuditRecorder recorder = new ModuleAuditRecorder(manifest, captured::add);

        assertThat(recorder.serviceKey()).isEqualTo("billing");

        recorder.record("Invoice", null, "CREATED", "anon");
        UUID tenantId = UUID.randomUUID();
        OlympusPrincipal user = PrincipalClaims.builder()
                .tenantId(tenantId)
                .tenantKey("acme")
                .username("ada")
                .permissions(Set.of("BILLING_READ"))
                .build()
                .toPrincipal();
        TenantTestSupport.asUser(user, () -> recorder.record("Invoice", 42L, "UPDATED", "total=100"));

        assertThat(captured).hasSize(2);
        assertThat(captured.get(0).actorUsername()).isEqualTo("system");
        assertThat(captured.get(0).entityId()).isNull();
        assertThat(captured.get(1).service()).isEqualTo("billing");
        assertThat(captured.get(1).tenantId()).isEqualTo(tenantId);
        assertThat(captured.get(1).tenantKey()).isEqualTo("acme");
        assertThat(captured.get(1).actorUsername()).isEqualTo("ada");
        assertThat(captured.get(1).entityId()).isEqualTo("42");
    }

    @Test
    void loggingPublisherHandlesNullAndLineBreaks() {
        LoggingModuleAuditPublisher publisher = new LoggingModuleAuditPublisher();
        publisher.publish(null);
        publisher.publish(new ModuleAuditEvent("svc", "E", "1", "ACT", UUID.randomUUID(), "t", "u", "ada\r\n",
                null, null));
    }
}
