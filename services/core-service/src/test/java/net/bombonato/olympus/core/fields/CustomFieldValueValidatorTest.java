package net.bombonato.olympus.core.fields;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.common.web.ApiException;

class CustomFieldValueValidatorTest {

    @Test
    void textNumberDateAndCheckbox() {
        assertEquals("hello", CustomFieldValueValidator.normalize(FieldType.TEXT, List.of(), false, " hello "));
        assertNull(CustomFieldValueValidator.normalize(FieldType.TEXT, List.of(), false, "  "));
        assertThrows(ApiException.class, () -> CustomFieldValueValidator.normalize(FieldType.TEXTAREA, List.of(), true, ""));
        assertEquals("12.5", CustomFieldValueValidator.normalize(FieldType.NUMBER, List.of(), true, "12.5"));
        assertEquals("-3", CustomFieldValueValidator.normalize(FieldType.NUMBER, List.of(), true, "-3"));
        assertThrows(ApiException.class, () -> CustomFieldValueValidator.normalize(FieldType.NUMBER, List.of(), true, "12a"));
        assertEquals("2026-11-17", CustomFieldValueValidator.normalize(FieldType.DATE, List.of(), true, "2026-11-17"));
        assertThrows(ApiException.class, () -> CustomFieldValueValidator.normalize(FieldType.DATE, List.of(), true, "17/11/2026"));
        assertEquals("true", CustomFieldValueValidator.normalize(FieldType.CHECKBOX, List.of(), true, "TRUE"));
        assertEquals("false", CustomFieldValueValidator.normalize(FieldType.CHECKBOX, List.of(), false, "false"));
        assertThrows(ApiException.class, () -> CustomFieldValueValidator.normalize(FieldType.CHECKBOX, List.of(), true, "yes"));
    }

    @Test
    void optionsOnlyForChoiceTypesAndValuesMustMatch() {
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.validateDefinition("nickname", "Nickname", FieldType.TEXT, null, List.of("a")));
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.validateDefinition("color", "Color", FieldType.SELECT, null, List.of()));
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.validateDefinition("color", "Color", FieldType.RADIO, null, List.of("red,blue")));
        CustomFieldValueValidator.validateDefinition("color", "Color", FieldType.SELECT, "red", List.of("red", "blue"));

        List<String> options = List.of("red", "blue", "green");
        assertEquals("blue", CustomFieldValueValidator.normalize(FieldType.SELECT, options, true, "blue"));
        assertEquals("red", CustomFieldValueValidator.normalize(FieldType.RADIO, options, true, "red"));
        assertThrows(ApiException.class, () -> CustomFieldValueValidator.normalize(FieldType.SELECT, options, true, "yellow"));
        assertThrows(ApiException.class, () -> CustomFieldValueValidator.normalize(FieldType.SELECT, options, true, " "));
        assertEquals("blue,green", CustomFieldValueValidator.normalize(FieldType.SELECT_MULTIPLE, options, true, " blue, green "));
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.normalize(FieldType.SELECT_MULTIPLE, options, true, "red,,blue"));
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.normalize(FieldType.SELECT_MULTIPLE, options, true, "red,red"));
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.normalize(FieldType.SELECT_MULTIPLE, options, false, "red,yellow"));
    }

    @Test
    void definitionRejectsBadNamesAndInvalidDefaults() {
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.validateDefinition("1bad", "Label", FieldType.TEXT, null, null));
        assertThrows(ApiException.class,
                () -> CustomFieldValueValidator.validateDefinition("age", "Age", FieldType.NUMBER, "nope", null));
        CustomFieldValueValidator.validateDefinition("age", "Age", FieldType.NUMBER, "10", null);
    }
}
