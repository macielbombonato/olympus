package net.bombonato.olympus.auth.sso;

import java.util.LinkedHashSet;
import java.util.Set;

/** Scope lists: space- or comma-separated, de-duplicated, always starting with {@code openid}. */
public final class SsoScopes {

    public static final String OPENID = "openid";
    public static final String DEFAULT = "openid email profile";

    private SsoScopes() {
    }

    public static Set<String> parse(String raw) {
        Set<String> scopes = new LinkedHashSet<>();
        scopes.add(OPENID);
        String source = raw == null || raw.isBlank() ? DEFAULT : raw;
        for (String scope : source.split("[\\s,]+")) {
            if (!scope.isBlank()) {
                scopes.add(scope.trim());
            }
        }
        return scopes;
    }

    public static String normalize(String raw) {
        return String.join(" ", parse(raw));
    }
}
