package net.bombonato.olympus.auth.support;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import net.bombonato.olympus.common.security.OlympusAuthentication;
import net.bombonato.olympus.common.security.OlympusClaims;
import net.bombonato.olympus.common.security.OlympusPrincipal;

/** Runs an action with a temporary principal so {@code AuditPublisher.record} attributes public flows. */
public final class AuditSupport {

    private AuditSupport() {
    }

    public static void asUser(UUID userId, String username, String tenantKey, Runnable action) {
        OlympusPrincipal principal = new OlympusPrincipal(
                userId, username, username, null, tenantKey, null, false, Set.of(), List.of(), null);
        Instant now = Instant.now();
        Jwt jwt = Jwt.withTokenValue("audit")
                .header("alg", "none")
                .subject(userId.toString())
                .issuer("olympus")
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .claim(OlympusClaims.USERNAME, username)
                .build();
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        try {
            SecurityContextHolder.getContext().setAuthentication(new OlympusAuthentication(principal, jwt, List.of()));
            action.run();
        } finally {
            if (previous == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.getContext().setAuthentication(previous);
            }
        }
    }
}
