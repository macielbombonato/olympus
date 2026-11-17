package net.bombonato.olympus.common.security;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** Maps validated JWT claims to an {@link OlympusAuthentication}. */
public class OlympusJwtConverter implements Converter<Jwt, OlympusAuthentication> {

    public static final String ROLE_ROOT = "ROLE_ROOT";
    public static final String PERMISSION_PREFIX = "PERM_";

    @Override
    public OlympusAuthentication convert(Jwt jwt) {
        OlympusPrincipal principal = toPrincipal(jwt);
        List<GrantedAuthority> authorities = new ArrayList<>();
        if (principal.root()) {
            authorities.add(new SimpleGrantedAuthority(ROLE_ROOT));
        }
        principal.permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority(PERMISSION_PREFIX + p)));
        return new OlympusAuthentication(principal, jwt, authorities);
    }

    public static OlympusPrincipal toPrincipal(Jwt jwt) {
        List<String> perms = jwt.getClaimAsStringList(OlympusClaims.PERMISSIONS);
        List<String> groups = jwt.getClaimAsStringList(OlympusClaims.GROUPS);
        Boolean root = jwt.getClaimAsBoolean(OlympusClaims.ROOT);
        String tid = jwt.getClaimAsString(OlympusClaims.TENANT_ID);
        Set<String> permSet = perms == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(perms));
        return new OlympusPrincipal(
                UUID.fromString(jwt.getSubject()),
                jwt.getClaimAsString(OlympusClaims.USERNAME),
                jwt.getClaimAsString(OlympusClaims.NAME),
                jwt.getClaimAsString(OlympusClaims.EMAIL),
                jwt.getClaimAsString(OlympusClaims.TENANT),
                tid == null ? null : UUID.fromString(tid),
                Boolean.TRUE.equals(root),
                permSet,
                groups == null ? List.of() : List.copyOf(groups),
                jwt.getClaimAsString(OlympusClaims.LOCALE));
    }
}
