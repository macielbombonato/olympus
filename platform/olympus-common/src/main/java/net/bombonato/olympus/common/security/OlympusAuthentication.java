package net.bombonato.olympus.common.security;

import java.util.Collection;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** Authentication backed by a validated Olympus JWT. */
public class OlympusAuthentication extends AbstractAuthenticationToken {

    private final OlympusPrincipal principal;
    private final Jwt jwt;

    public OlympusAuthentication(OlympusPrincipal principal, Jwt jwt, Collection<? extends GrantedAuthority> authorities) {
        super(authorities);
        this.principal = principal;
        this.jwt = jwt;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return jwt.getTokenValue();
    }

    @Override
    public OlympusPrincipal getPrincipal() {
        return principal;
    }

    @Override
    public String getName() {
        return principal.username();
    }

    public Jwt getJwt() {
        return jwt;
    }
}
