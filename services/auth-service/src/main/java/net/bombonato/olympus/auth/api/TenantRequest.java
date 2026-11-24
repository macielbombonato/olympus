package net.bombonato.olympus.auth.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record TenantRequest(
        @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9-]{0,62}$") String key,
        @NotBlank @Size(max = 200) String name,
        @Size(max = 40) String appName,
        @Size(max = 32) String paletteId,
        @Size(max = 32) String iconId,
        Boolean showAds,
        @Size(max = 200) String adClient,
        @Size(max = 200) String adSlot,
        @Size(max = 200) String analyticsId,
        Boolean sendAuthEmail,
        Boolean emailUseTenantConfig,
        @Size(max = 320) String emailFrom,
        @Size(max = 255) String smtpHost,
        @Min(1) @Max(65535) Integer smtpPort,
        @Size(max = 255) String smtpUsername,
        @Size(max = 500) String smtpPassword,
        Boolean smtpTls,
        /** Master tenant. Null/omitted = top-level tenant (no master). */
        java.util.UUID parentTenantId) {
}
