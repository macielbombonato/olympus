package net.bombonato.olympus.sdk.security;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * The authenticated caller, read from a validated Olympus access token.
 *
 * <p>{@code root} (rootuser / members of a root group) bypasses permission checks only. It never widens the data
 * scope: {@code tenantId} is always the tenant the user is signed into, root or not.
 */
public record OlympusPrincipal(
        UUID userId,
        String username,
        String name,
        String email,
        UUID tenantId,
        String tenantKey,
        boolean root,
        Set<String> permissions,
        List<String> groups,
        String locale) {

    public OlympusPrincipal {
        permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        groups = groups == null ? List.of() : List.copyOf(groups);
    }

    /** True when the caller is root or holds the permission. */
    public boolean has(String permission) {
        return root || permissions.contains(permission);
    }

    /** True when the caller is root or holds every permission. */
    public boolean hasAll(Collection<String> required) {
        return root || permissions.containsAll(required);
    }

    /** True when the caller is root or holds at least one of the permissions. */
    public boolean hasAny(Collection<String> anyOf) {
        if (root) {
            return true;
        }
        if (anyOf == null || anyOf.isEmpty()) {
            return false;
        }
        for (String permission : anyOf) {
            if (permissions.contains(permission)) {
                return true;
            }
        }
        return false;
    }

    /** True when the caller is root or holds at least one of the permissions. */
    public boolean hasAny(String... anyOf) {
        return anyOf != null && hasAny(List.of(anyOf));
    }

    /**
     * Maps the claims of a validated token. Missing {@code tid} yields a principal without tenant (rejected by
     * {@code TenantContextFilter}); a malformed subject or {@code tid} throws {@link IllegalArgumentException}.
     */
    public static OlympusPrincipal fromJwt(Jwt jwt) {
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Token has no subject");
        }
        String tid = jwt.getClaimAsString(OlympusClaims.TENANT_ID);
        List<String> perms = stringList(jwt.getClaims().get(OlympusClaims.PERMISSIONS));
        return new OlympusPrincipal(
                UUID.fromString(subject),
                jwt.getClaimAsString(OlympusClaims.USERNAME),
                jwt.getClaimAsString(OlympusClaims.NAME),
                jwt.getClaimAsString(OlympusClaims.EMAIL),
                tid == null || tid.isBlank() ? null : UUID.fromString(tid),
                jwt.getClaimAsString(OlympusClaims.TENANT),
                isTrue(jwt.getClaims().get(OlympusClaims.ROOT)),
                new LinkedHashSet<>(perms),
                stringList(jwt.getClaims().get(OlympusClaims.GROUPS)),
                jwt.getClaimAsString(OlympusClaims.LOCALE));
    }

    private static boolean isTrue(Object value) {
        return value instanceof Boolean bool ? bool : value instanceof String text && Boolean.parseBoolean(text);
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof Collection<?> items)) {
            return List.of();
        }
        return items.stream().filter(item -> item != null).map(Object::toString).toList();
    }
}
