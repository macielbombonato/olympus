package net.bombonato.olympus.core.fields;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.TestPrincipals;

class CustomFieldServiceTest {

    private final CustomFieldRepository fields = mock(CustomFieldRepository.class);
    private final CustomFieldValueRepository values = mock(CustomFieldValueRepository.class);
    private final AuditPublisher audit = mock(AuditPublisher.class);
    private final OlympusPrincipal caller = TestPrincipals.of(UUID.randomUUID(), "acme", false);
    private final UUID userId = UUID.randomUUID();
    private CustomFieldService service;

    @BeforeEach
    void setUp() {
        OlympusProperties props = new OlympusProperties();
        props.setServiceName("core-service");
        service = new CustomFieldService(fields, values, audit, props);
        when(fields.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static CustomFieldEntity field(String name, FieldType type, int order, boolean required,
            List<String> options) {
        CustomFieldEntity f = new CustomFieldEntity();
        f.setId(UUID.randomUUID());
        f.setTenantKey("acme");
        f.setName(name);
        f.setLabel(name);
        f.setType(type);
        f.setSortOrder(order);
        f.setRequired(required);
        f.setOptions(options);
        return f;
    }

    private static CustomFieldValueEntity value(CustomFieldEntity field, UUID userId, String v) {
        CustomFieldValueEntity row = new CustomFieldValueEntity();
        row.setId(UUID.randomUUID());
        row.setField(field);
        row.setUserId(userId);
        row.setValue(v);
        return row;
    }

    @Test
    void createStoresTrimmedDefinitionInTheCallerTenant() {
        CustomFieldRequest req = new CustomFieldRequest("shirt", "  Shirt size ", FieldType.SELECT, " ", true, null,
                List.of(" S ", "M"));

        CustomFieldResponse r = service.create(caller, req);

        ArgumentCaptor<CustomFieldEntity> saved = ArgumentCaptor.forClass(CustomFieldEntity.class);
        verify(fields).save(saved.capture());
        assertThat(saved.getValue().getTenantKey()).isEqualTo("acme");
        assertThat(saved.getValue().getCreatedAt()).isEqualTo(saved.getValue().getUpdatedAt());
        assertThat(r.label()).isEqualTo("Shirt size");
        assertThat(r.defaultValue()).isNull();
        assertThat(r.options()).containsExactly("S", "M");
        assertThat(r.sortOrder()).isZero();
        assertThat(r.required()).isTrue();
        verify(audit).record(eq("core-service"), eq("custom-field"), any(), eq("CREATE"), eq("shirt"));
    }

    @Test
    void createRejectsDuplicateNames() {
        when(fields.existsByTenantKeyAndName("acme", "nick")).thenReturn(true);
        assertThatThrownBy(() -> service.create(caller,
                new CustomFieldRequest("nick", "Nick", FieldType.TEXT, null, false, 1, null)))
                .isInstanceOf(ApiException.class).hasMessageContaining("already exists");
    }

    @Test
    void updateIsScopedToTheTenantAndChecksNameClashes() {
        CustomFieldEntity existing = field("nick", FieldType.TEXT, 0, false, null);
        when(fields.findByIdAndTenantKey(existing.getId(), "acme")).thenReturn(Optional.of(existing));

        CustomFieldResponse r = service.update(caller, existing.getId(),
                new CustomFieldRequest("nickname", "Nickname", FieldType.TEXT, " Bob ", false, 3, List.of()));

        assertThat(r.name()).isEqualTo("nickname");
        assertThat(r.defaultValue()).isEqualTo("Bob");
        assertThat(r.sortOrder()).isEqualTo(3);
        assertThat(r.options()).isEmpty();

        when(fields.existsByTenantKeyAndNameAndIdNot("acme", "taken", existing.getId())).thenReturn(true);
        assertThatThrownBy(() -> service.update(caller, existing.getId(),
                new CustomFieldRequest("taken", "Taken", FieldType.TEXT, null, false, null, null)))
                .hasMessageContaining("already exists");

        UUID foreign = UUID.randomUUID();
        when(fields.findByIdAndTenantKey(foreign, "acme")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(caller, foreign,
                new CustomFieldRequest("x", "X", FieldType.TEXT, null, false, null, null)))
                .hasMessageContaining("not found");
    }

    @Test
    void deleteRemovesAndAudits() {
        CustomFieldEntity existing = field("nick", FieldType.TEXT, 0, false, null);
        when(fields.findByIdAndTenantKey(existing.getId(), "acme")).thenReturn(Optional.of(existing));

        service.delete(caller, existing.getId());

        verify(fields).delete(existing);
        verify(audit).record(anyString(), eq("custom-field"), eq(existing.getId()), eq("DELETE"), eq("nick"));
        assertThatThrownBy(() -> service.delete(caller, UUID.randomUUID())).isInstanceOf(ApiException.class);
    }

    @Test
    void listMapsEveryField() {
        when(fields.findByTenantKeyOrderBySortOrderAscNameAsc("acme"))
                .thenReturn(List.of(field("a", FieldType.TEXT, 0, false, null)));
        assertThat(service.list(caller)).extracting(CustomFieldResponse::name).containsExactly("a");
    }

    @Test
    void readValuesSortsBySortOrderThenNameAndDropsUnknownFields() {
        CustomFieldEntity b = field("b", FieldType.TEXT, 1, false, null);
        CustomFieldEntity a = field("a", FieldType.TEXT, 1, false, null);
        CustomFieldEntity first = field("z", FieldType.TEXT, 0, false, null);
        CustomFieldEntity orphan = field("gone", FieldType.TEXT, 0, false, null);
        when(fields.findByTenantKeyOrderBySortOrderAscNameAsc("acme")).thenReturn(List.of(first, a, b));
        when(values.findByUserIdAndField_TenantKey(userId, "acme")).thenReturn(List.of(
                value(b, userId, "vb"), value(orphan, userId, "x"), value(a, userId, "va"), value(first, userId, "vz")));

        List<FieldValueResponse> r = service.readValues(caller, userId);

        assertThat(r).extracting(FieldValueResponse::value).containsExactly("vz", "va", "vb");
    }

    @Test
    void writeValuesCreatesUpdatesDeletesAndKeepsUntouchedOnes() {
        CustomFieldEntity nick = field("nick", FieldType.TEXT, 0, false, null);
        CustomFieldEntity age = field("age", FieldType.NUMBER, 1, false, null);
        CustomFieldEntity color = field("color", FieldType.RADIO, 2, false, List.of("red", "blue"));
        CustomFieldEntity kept = field("kept", FieldType.CHECKBOX, 3, false, null);
        CustomFieldEntity nothing = field("nothing", FieldType.DATE, 4, false, null);
        when(fields.findByTenantKeyOrderBySortOrderAscNameAsc("acme"))
                .thenReturn(List.of(nick, age, color, kept, nothing));
        CustomFieldValueEntity ageRow = value(age, userId, "30");
        CustomFieldValueEntity colorRow = value(color, userId, "red");
        CustomFieldValueEntity keptRow = value(kept, userId, "TRUE");
        when(values.findByUserIdAndField_TenantKey(userId, "acme")).thenReturn(List.of(ageRow, colorRow, keptRow));
        when(values.findByField_IdAndUserId(any(), eq(userId))).thenReturn(Optional.empty());
        when(values.findByField_IdAndUserId(age.getId(), userId)).thenReturn(Optional.of(ageRow));
        when(values.findByField_IdAndUserId(color.getId(), userId)).thenReturn(Optional.of(colorRow));
        when(values.findByField_IdAndUserId(kept.getId(), userId)).thenReturn(Optional.of(keptRow));

        List<FieldValueResponse> r = service.writeValues(caller, userId, List.of(
                new FieldValueInput(nick.getId(), " Ada "),
                new FieldValueInput(age.getId(), "31"),
                new FieldValueInput(color.getId(), " ")));

        assertThat(r).extracting(FieldValueResponse::value).containsExactly("Ada", "31", "true");
        verify(values).delete(colorRow);
        assertThat(ageRow.getValue()).isEqualTo("31");
        assertThat(keptRow.getValue()).isEqualTo("true");
        ArgumentCaptor<CustomFieldValueEntity> saved = ArgumentCaptor.forClass(CustomFieldValueEntity.class);
        verify(values, org.mockito.Mockito.times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(CustomFieldValueEntity::getValue)
                .containsExactlyInAnyOrder("Ada", "31", "true");
        verify(audit).record(anyString(), eq("custom-field-value"), eq(userId), eq("UPDATE"), eq("fields=3"));
    }

    @Test
    void unchangedValueIsNotSavedAgain() {
        CustomFieldEntity nick = field("nick", FieldType.TEXT, 0, false, null);
        CustomFieldValueEntity row = value(nick, userId, "Ada");
        when(fields.findByTenantKeyOrderBySortOrderAscNameAsc("acme")).thenReturn(List.of(nick));
        when(values.findByUserIdAndField_TenantKey(userId, "acme")).thenReturn(List.of(row));
        when(values.findByField_IdAndUserId(nick.getId(), userId)).thenReturn(Optional.of(row));

        service.writeValues(caller, userId, List.of(new FieldValueInput(nick.getId(), "Ada")));

        verify(values, never()).save(any());
    }

    @Test
    void writeValuesRejectsBadInput() {
        CustomFieldEntity required = field("req", FieldType.TEXT, 0, true, null);
        when(fields.findByTenantKeyOrderBySortOrderAscNameAsc("acme")).thenReturn(List.of(required));
        when(values.findByUserIdAndField_TenantKey(userId, "acme")).thenReturn(new ArrayList<>());

        assertThatThrownBy(() -> service.writeValues(caller, userId, null)).hasMessageContaining("values are required");
        assertThatThrownBy(() -> service.writeValues(caller, userId,
                Arrays.asList(new FieldValueInput(null, "x")))).hasMessageContaining("duplicate or missing");
        assertThatThrownBy(() -> service.writeValues(caller, userId, List.of(
                new FieldValueInput(required.getId(), "a"), new FieldValueInput(required.getId(), "b"))))
                .hasMessageContaining("duplicate or missing");
        assertThatThrownBy(() -> service.writeValues(caller, userId,
                List.of(new FieldValueInput(UUID.randomUUID(), "x")))).hasMessageContaining("Unknown custom field");
        assertThatThrownBy(() -> service.writeValues(caller, userId, List.of()))
                .hasMessageContaining("value is required");
    }
}
