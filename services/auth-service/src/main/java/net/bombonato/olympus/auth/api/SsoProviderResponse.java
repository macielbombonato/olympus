package net.bombonato.olympus.auth.api;

import java.time.Instant;
import java.util.UUID;

/** Administration view of an SSO provider. The client secret is never returned: only whether one is stored. */
public record SsoProviderResponse(
        UUID id,
        String key,
        String type,
        String displayName,
        String issuerUri,
        String clientId,
        boolean clientSecretSet,
        String scopes,
        boolean enabled,
        boolean global,
        UUID tenantId,
        String tenantKey,
        String tenantName,
        String allowedHostedDomain,
        /** Redirect URI to register at the identity provider. */
        String redirectUri,
        /** False for a global provider when the caller lacks {@code SSO_GLOBAL_MANAGE}. */
        boolean editable,
        Instant createdAt,
        Instant updatedAt) {
}
