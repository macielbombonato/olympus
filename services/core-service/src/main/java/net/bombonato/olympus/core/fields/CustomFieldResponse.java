package net.bombonato.olympus.core.fields;

import java.util.List;
import java.util.UUID;

public record CustomFieldResponse(
        UUID id,
        String name,
        String label,
        FieldType type,
        String defaultValue,
        boolean required,
        int sortOrder,
        List<String> options) {

    public static CustomFieldResponse from(CustomFieldEntity field) {
        List<String> options = field.getOptions() == null ? List.of() : List.copyOf(field.getOptions());
        return new CustomFieldResponse(
                field.getId(),
                field.getName(),
                field.getLabel(),
                field.getType(),
                field.getDefaultValue(),
                field.isRequired(),
                field.getSortOrder(),
                options);
    }
}
