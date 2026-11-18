package net.bombonato.olympus.sdk.tenant;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;

import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.web.ProblemResponses;

/**
 * Opens the {@link TenantContext} of an authenticated request from its token and closes it afterwards.
 * A token without a tenant ({@code tid}) is rejected with {@code 403}; malformed identity claims with {@code 401}.
 */
public class TenantContextFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Jwt jwt = jwt(SecurityContextHolder.getContext().getAuthentication());
        if (jwt == null) {
            TenantContext.clear();
            chain.doFilter(request, response);
            return;
        }
        OlympusPrincipal principal;
        try {
            principal = OlympusPrincipal.fromJwt(jwt);
        } catch (IllegalArgumentException ex) {
            SecurityContextHolder.clearContext();
            ProblemResponses.write(response, HttpStatus.UNAUTHORIZED, "Invalid token claims", request.getRequestURI());
            return;
        }
        if (principal.tenantId() == null) {
            ProblemResponses.write(response, HttpStatus.FORBIDDEN, "Token has no tenant", request.getRequestURI());
            return;
        }
        TenantContext.open(principal);
        try {
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    static Jwt jwt(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated() && authentication.getPrincipal() instanceof Jwt jwt) {
            return jwt;
        }
        return null;
    }
}
