package net.bombonato.olympus.auth.support;

import jakarta.servlet.http.HttpServletRequest;

public final class ClientAddress {

    private ClientAddress() {
    }

    public static String ip(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return Texts.limit(forwarded.split(",")[0], 64);
        }
        return Texts.limit(request.getRemoteAddr(), 64);
    }

    public static String userAgent(HttpServletRequest request) {
        return Texts.limit(request.getHeader("User-Agent"), 512);
    }
}
