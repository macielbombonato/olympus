package net.bombonato.olympus.gateway.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Service-to-service shared secret header ({@code X-Internal-Key}), compared in constant time. */
public final class InternalKey {

    public static final String HEADER = "X-Internal-Key";

    private InternalKey() {
    }

    public static boolean matches(String expected, String provided) {
        if (expected == null || expected.isEmpty() || provided == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }
}
