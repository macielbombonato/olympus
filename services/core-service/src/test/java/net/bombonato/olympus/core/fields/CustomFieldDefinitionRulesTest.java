package net.bombonato.olympus.core.fields;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class CustomFieldDefinitionRulesTest {

    @Test
    void definitionNeedsLabelAndType() {
        assertThatThrownBy(() -> CustomFieldValueValidator.validateDefinition("ok", null, FieldType.TEXT, null, null))
                .hasMessageContaining("label");
        assertThatThrownBy(() -> CustomFieldValueValidator.validateDefinition("ok", " ", FieldType.TEXT, null, null))
                .hasMessageContaining("label");
        assertThatThrownBy(() -> CustomFieldValueValidator.validateDefinition("ok", "x".repeat(256), FieldType.TEXT,
                null, null)).hasMessageContaining("label");
        assertThatThrownBy(() -> CustomFieldValueValidator.validateDefinition("ok", "Ok", null, null, null))
                .hasMessageContaining("type");
        assertThatThrownBy(() -> CustomFieldValueValidator.validateDefinition(null, "Ok", FieldType.TEXT, null, null))
                .hasMessageContaining("name");
        assertThatThrownBy(() -> CustomFieldValueValidator.normalize(null, List.of(), false, "x"))
                .hasMessageContaining("type");
    }

    @Test
    void defaultValueMustBeValidForTheType() {
        assertThatThrownBy(() -> CustomFieldValueValidator.validateDefinition("age", "Age", FieldType.NUMBER, "abc",
                null)).hasMessageContaining("number");
        CustomFieldValueValidator.validateDefinition("age", "Age", FieldType.NUMBER, "42", null);
        CustomFieldValueValidator.validateDefinition("age", "Age", FieldType.NUMBER, " ", null);
    }

    @Test
    void optionsRules() {
        assertThat(CustomFieldValueValidator.cleanOptions(FieldType.TEXT, Arrays.asList(null, " "))).isEmpty();
        assertThatThrownBy(() -> CustomFieldValueValidator.cleanOptions(FieldType.TEXT, List.of("a")))
                .hasMessageContaining("only allowed");
        assertThatThrownBy(() -> CustomFieldValueValidator.cleanOptions(FieldType.SELECT, null))
                .hasMessageContaining("required");
        assertThatThrownBy(() -> CustomFieldValueValidator.cleanOptions(FieldType.RADIO, List.of()))
                .hasMessageContaining("required");
        List<String> many = IntStream.range(0, 101).mapToObj(i -> "o" + i).toList();
        assertThatThrownBy(() -> CustomFieldValueValidator.cleanOptions(FieldType.SELECT, many))
                .hasMessageContaining("too many");
        assertThatThrownBy(() -> CustomFieldValueValidator.cleanOptions(FieldType.SELECT, Collections.singletonList(null)))
                .hasMessageContaining("blank");
        assertThatThrownBy(() -> CustomFieldValueValidator.cleanOptions(FieldType.SELECT, List.of("x".repeat(201))))
                .hasMessageContaining("too long");
        assertThatThrownBy(() -> CustomFieldValueValidator.cleanOptions(FieldType.SELECT, List.of("a", " a")))
                .hasMessageContaining("duplicate");
    }

    @Test
    void valueRules() {
        assertThatThrownBy(() -> CustomFieldValueValidator.normalize(FieldType.TEXT, null, false, "a\0b"))
                .hasMessageContaining("illegal");
        assertThatThrownBy(() -> CustomFieldValueValidator.normalize(FieldType.SELECT, null, false, "a"))
                .hasMessageContaining("allowed options");
        assertThatThrownBy(() -> CustomFieldValueValidator.normalize(FieldType.SELECT_MULTIPLE, null, false, "a"))
                .hasMessageContaining("options are required");
        assertThatThrownBy(() -> CustomFieldValueValidator.normalize(FieldType.SELECT_MULTIPLE, List.of(), false, "a"))
                .hasMessageContaining("options are required");
        assertThat(CustomFieldValueValidator.normalize(FieldType.DATE, null, false, "2026-02-03"))
                .isEqualTo("2026-02-03");
        assertThat(CustomFieldValueValidator.normalize(FieldType.CHECKBOX, null, false, "FALSE")).isEqualTo("false");
        assertThat(CustomFieldValueValidator.needsOptions(FieldType.RADIO)).isTrue();
        assertThat(CustomFieldValueValidator.needsOptions(FieldType.SELECT_MULTIPLE)).isTrue();
        assertThat(CustomFieldValueValidator.needsOptions(FieldType.DATE)).isFalse();
    }
}
