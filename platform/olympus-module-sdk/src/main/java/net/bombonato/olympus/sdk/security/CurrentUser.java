package net.bombonato.olympus.sdk.security;

import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import net.bombonato.olympus.sdk.tenant.TenantContext;

/** The caller of the current request (as resolved by {@code TenantContextFilter}). */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static Optional<OlympusPrincipal> find() {
        return TenantContext.currentPrincipal();
    }

    public static OlympusPrincipal get() {
        return find().orElseThrow(() -> new IllegalStateException("No authenticated Olympus user in this thread"));
    }

    public static boolean has(String permission) {
        return find().map(p -> p.has(permission)).orElse(false);
    }

    public static boolean hasAny(String... permissions) {
        return find().map(p -> p.hasAny(permissions)).orElse(false);
    }

    public static boolean isRoot() {
        return find().map(OlympusPrincipal::root).orElse(false);
    }

    /** Raw bearer token of the current request, to call platform services on behalf of the user. */
    public static Optional<String> token() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            return Optional.of(jwt.getToken().getTokenValue());
        }
        return Optional.empty();
    }
}
