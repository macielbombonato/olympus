package net.bombonato.olympus.core.fields;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CustomFieldRequest(
        @NotBlank @Size(max = 64) String name,
        @NotBlank @Size(max = 255) String label,
        @NotNull FieldType type,
        @Size(max = 4000) String defaultValue,
        boolean required,
        Integer sortOrder,
        List<String> options) {
}
