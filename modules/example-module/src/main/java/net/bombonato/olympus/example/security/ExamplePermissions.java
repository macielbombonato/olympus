package net.bombonato.olympus.example.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.springframework.security.oauth2.jwt.Jwt;

/** Allowed when the JWT {@code root} claim is true or {@code perms} contains the permission. */
public final class ExamplePermissions {

    private ExamplePermissions() {
    }

    public static boolean allowed(Jwt jwt, String permission) {
        return jwt != null && (isRoot(jwt) || permissions(jwt).contains(permission));
    }

    public static boolean isRoot(Jwt jwt) {
        if (jwt == null) {
            return false;
        }
        Object value = jwt.getClaims().get("root");
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text) {
            return Boolean.parseBoolean(text);
        }
        return false;
    }

    public static List<String> permissions(Jwt jwt) {
        if (jwt == null) {
            return List.of();
        }
        Object value = jwt.getClaims().get("perms");
        if (!(value instanceof Collection<?> collection)) {
            return List.of();
        }
        List<String> perms = new ArrayList<>();
        for (Object item : collection) {
            if (item != null) {
                perms.add(item.toString());
            }
        }
        return List.copyOf(perms);
    }
}
