package net.bombonato.olympus.core.branding;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record BrandingRequest(
        @NotBlank @Size(max = 40) String appName,
        @NotBlank @Size(max = 32) String paletteId) {
}
