package net.bombonato.olympus.example.task;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import net.bombonato.olympus.example.security.ExamplePermissionChecker;
import net.bombonato.olympus.example.web.ApiProblemException;

final class Claims {

    private Claims() {
    }

    static Jwt jwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Jwt jwt = ExamplePermissionChecker.jwt(authentication);
        if (jwt == null && authentication instanceof JwtAuthenticationToken token) {
            jwt = token.getToken();
        }
        if (jwt == null) {
            throw new ApiProblemException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return jwt;
    }

    static String tenant() {
        String tenant = jwt().getClaimAsString("tenant");
        return tenant == null ? "" : tenant;
    }

    static String username() {
        String username = jwt().getClaimAsString("username");
        return username == null || username.isBlank() ? "unknown" : username;
    }
}
