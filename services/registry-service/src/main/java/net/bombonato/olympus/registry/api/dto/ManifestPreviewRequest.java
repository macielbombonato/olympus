package net.bombonato.olympus.registry.api.dto;

import jakarta.validation.constraints.NotBlank;

public record ManifestPreviewRequest(@NotBlank String baseUrl) {
}
