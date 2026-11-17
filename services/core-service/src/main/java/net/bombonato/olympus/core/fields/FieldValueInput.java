package net.bombonato.olympus.core.fields;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record FieldValueInput(@NotNull UUID fieldId, String value) {
}
