package net.bombonato.olympus.core.fields;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** JPA callbacks are not fired by the mocked repositories, so they are exercised directly. */
class CustomFieldEntityLifecycleBehaviourTest {

    @Test
    void onCreateFillsOnlyTheTimestampsThatAreMissing() {
        CustomFieldEntity fresh = new CustomFieldEntity();
        fresh.onCreate();
        assertThat(fresh.getCreatedAt()).isNotNull().isEqualTo(fresh.getUpdatedAt());

        Instant created = Instant.parse("2020-01-01T00:00:00Z");
        CustomFieldEntity createdOnly = new CustomFieldEntity();
        createdOnly.setCreatedAt(created);
        createdOnly.onCreate();
        assertThat(createdOnly.getCreatedAt()).isEqualTo(created);
        assertThat(createdOnly.getUpdatedAt()).isNotNull().isAfter(created);

        Instant updated = Instant.parse("2021-06-01T00:00:00Z");
        CustomFieldEntity updatedOnly = new CustomFieldEntity();
        updatedOnly.setUpdatedAt(updated);
        updatedOnly.onCreate();
        assertThat(updatedOnly.getCreatedAt()).isNotNull();
        assertThat(updatedOnly.getUpdatedAt()).isEqualTo(updated);

        CustomFieldEntity both = new CustomFieldEntity();
        both.setCreatedAt(created);
        both.setUpdatedAt(updated);
        both.onCreate();
        assertThat(both.getCreatedAt()).isEqualTo(created);
        assertThat(both.getUpdatedAt()).isEqualTo(updated);
    }

    @Test
    void onUpdateMovesUpdatedAtAndLeavesCreatedAt() {
        CustomFieldEntity row = populated();
        Instant created = row.getCreatedAt();

        row.onUpdate();

        assertThat(row.getCreatedAt()).isEqualTo(created);
        assertThat(row.getUpdatedAt()).isAfter(created);
    }

    @Test
    void accessorsRoundTripThePersistedColumns() {
        CustomFieldEntity row = populated();

        assertThat(row.getId()).isNotNull();
        assertThat(row.getTenantKey()).isEqualTo("acme");
        assertThat(row.getName()).isEqualTo("shirt");
        assertThat(row.getLabel()).isEqualTo("Shirt");
        assertThat(row.getType()).isEqualTo(FieldType.SELECT);
        assertThat(row.getDefaultValue()).isEqualTo("M");
        assertThat(row.isRequired()).isTrue();
        assertThat(row.getSortOrder()).isEqualTo(4);
        assertThat(row.getOptions()).containsExactly("S", "M");
    }

    private static CustomFieldEntity populated() {
        CustomFieldEntity row = new CustomFieldEntity();
        row.setId(UUID.randomUUID());
        row.setTenantKey("acme");
        row.setName("shirt");
        row.setLabel("Shirt");
        row.setType(FieldType.SELECT);
        row.setDefaultValue("M");
        row.setRequired(true);
        row.setSortOrder(4);
        row.setOptions(List.of("S", "M"));
        row.setCreatedAt(Instant.parse("2024-01-01T00:00:00Z"));
        row.setUpdatedAt(Instant.parse("2024-01-01T00:00:00Z"));
        return row;
    }
}
