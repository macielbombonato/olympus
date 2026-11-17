package net.bombonato.olympus.common.security;

import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Static access to the authenticated {@link OlympusPrincipal} of the current request. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static Optional<OlympusPrincipal> find() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof OlympusPrincipal p) {
            return Optional.of(p);
        }
        return Optional.empty();
    }

    public static OlympusPrincipal get() {
        return find().orElseThrow(() -> new IllegalStateException("No authenticated Olympus principal"));
    }

    /** Raw bearer token of the current request, if any (used to call other services on behalf of the user). */
    public static Optional<String> token() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof OlympusAuthentication oa) {
            return Optional.of(oa.getJwt().getTokenValue());
        }
        return Optional.empty();
    }
}
