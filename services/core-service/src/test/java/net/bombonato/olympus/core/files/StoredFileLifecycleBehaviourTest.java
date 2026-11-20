package net.bombonato.olympus.core.files;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** {@code @PrePersist} is skipped when the repository is mocked. */
class StoredFileLifecycleBehaviourTest {

    @Test
    void onCreateStampsAMissingTimestampAndKeepsAnExplicitOne() {
        StoredFileEntity fresh = new StoredFileEntity();
        fresh.onCreate();
        assertThat(fresh.getCreatedAt()).isNotNull();

        Instant at = Instant.parse("2024-03-01T00:00:00Z");
        StoredFileEntity explicit = populated(at);
        explicit.onCreate();
        assertThat(explicit.getCreatedAt()).isEqualTo(at);
    }

    @Test
    void metaResponseCopiesTheStoredColumns() {
        StoredFileEntity row = populated(Instant.parse("2024-03-01T00:00:00Z"));

        FileMetaResponse meta = FileMetaResponse.from(row);

        assertThat(meta.id()).isEqualTo(row.getId());
        assertThat(meta.tenantKey()).isEqualTo("acme");
        assertThat(meta.entity()).isEqualTo("user");
        assertThat(meta.entityId()).isEqualTo("u1");
        assertThat(meta.originalName()).isEqualTo("a.png");
        assertThat(meta.contentType()).isEqualTo("image/png");
        assertThat(meta.size()).isEqualTo(12L);
        assertThat(meta.publicRead()).isTrue();
        assertThat(meta.uploadedBy()).isEqualTo(row.getUploadedBy());
        assertThat(meta.createdAt()).isEqualTo(row.getCreatedAt());
        assertThat(meta.url()).isEqualTo("/api/core/files/" + row.getId() + "/content");
    }

    private static StoredFileEntity populated(Instant at) {
        StoredFileEntity row = new StoredFileEntity();
        row.setId(UUID.randomUUID());
        row.setTenantKey("acme");
        row.setEntity("user");
        row.setEntityId("u1");
        row.setOriginalName("a.png");
        row.setStoredPath("acme/user/u1/file.png");
        row.setContentType("image/png");
        row.setSize(12L);
        row.setPublicRead(true);
        row.setUploadedBy(UUID.randomUUID());
        row.setCreatedAt(at);
        return row;
    }
}
