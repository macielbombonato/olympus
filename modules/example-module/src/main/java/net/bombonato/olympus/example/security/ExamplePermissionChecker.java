package net.bombonato.olympus.example.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component("examplePerm")
public class ExamplePermissionChecker {

    public boolean has(String permission) {
        return ExamplePermissions.allowed(jwt(SecurityContextHolder.getContext().getAuthentication()), permission);
    }

    public static Jwt jwt(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken token) {
            return token.getToken();
        }
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            return jwt;
        }
        return null;
    }
}
