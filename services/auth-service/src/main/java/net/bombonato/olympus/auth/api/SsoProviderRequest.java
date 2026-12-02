package net.bombonato.olympus.auth.api;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Create/update an SSO provider. {@code clientSecret} blank on update keeps the stored secret; blank on create means
 * a public client (PKCE only, no client authentication). {@code tenantId} is required unless {@code global}.
 */
public record SsoProviderRequest(
        @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9-]{0,62}$") String key,
        /** {@code OIDC} (default when omitted). */
        @Size(max = 16) String type,
        @NotBlank @Size(max = 100) String displayName,
        @NotBlank @Size(max = 500) String issuerUri,
        @NotBlank @Size(max = 255) String clientId,
        @Size(max = 2000) String clientSecret,
        @Size(max = 500) String scopes,
        boolean enabled,
        boolean global,
        UUID tenantId,
        @Size(max = 255) String allowedHostedDomain) {
}
