package net.bombonato.olympus.core.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

/** {@code @PrePersist} is skipped when the repository is mocked. */
class AuditEventEntityLifecycleBehaviourTest {

    @Test
    void onCreateStampsAMissingTimestampAndKeepsAnExplicitOne() {
        AuditEventEntity fresh = new AuditEventEntity();
        fresh.onCreate();
        assertThat(fresh.getOccurredAt()).isNotNull();

        Instant at = Instant.parse("2024-05-01T12:00:00Z");
        AuditEventEntity explicit = populated(at);
        explicit.onCreate();
        assertThat(explicit.getOccurredAt()).isEqualTo(at);
    }

    @Test
    void viewCopiesEveryColumnIncludingANullId() {
        AuditEventEntity row = populated(Instant.parse("2024-05-01T12:00:00Z"));

        AuditEventView view = AuditEventView.from(row);

        assertThat(view.id()).isNull();
        assertThat(view.service()).isEqualTo("core-service");
        assertThat(view.entity()).isEqualTo("file");
        assertThat(view.entityId()).isEqualTo("f1");
        assertThat(view.action()).isEqualTo("DELETE");
        assertThat(view.tenantKey()).isEqualTo("acme");
        assertThat(view.actorId()).isEqualTo("u1");
        assertThat(view.actorUsername()).isEqualTo("ada");
        assertThat(view.details()).isEqualTo("removed");
        assertThat(view.occurredAt()).isEqualTo(row.getOccurredAt());
    }

    private static AuditEventEntity populated(Instant at) {
        AuditEventEntity row = new AuditEventEntity();
        row.setService("core-service");
        row.setEntity("file");
        row.setEntityId("f1");
        row.setAction("DELETE");
        row.setTenantKey("acme");
        row.setActorId("u1");
        row.setActorUsername("ada");
        row.setDetails("removed");
        row.setOccurredAt(at);
        return row;
    }
}
