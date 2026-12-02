package net.bombonato.olympus.auth.sso;

import java.net.URI;

import org.springframework.stereotype.Component;

import net.bombonato.olympus.auth.config.AuthProperties;

/**
 * Browser-facing SSO URLs, all derived from {@code OLYMPUS_PUBLIC_URL}. The gateway strips {@code /api/auth}, so the
 * auth-service paths {@code /sso/...} are public as {@code /api/auth/sso/...}.
 */
@Component
public class SsoUrls {

    public static final String PUBLIC_PREFIX = "/api/auth/sso";

    private final AuthProperties props;

    public SsoUrls(AuthProperties props) {
        this.props = props;
    }

    /** Redirect URI registered at the IdP: {@code <public-url>/api/auth/sso/<key>/callback}. */
    public String redirectUri(String providerKey) {
        return base() + PUBLIC_PREFIX + "/" + providerKey + "/callback";
    }

    /** Relative start URL used by the login page buttons. */
    public static String startPath(String providerKey) {
        return PUBLIC_PREFIX + "/" + providerKey + "/start";
    }

    /** Cookie path of the pending-login cookie (start + callback of every provider). */
    public String flowCookiePath() {
        return basePath() + PUBLIC_PREFIX + "/";
    }

    /** Cookie path of the one-shot session ticket (only {@code POST /api/auth/sso/session}). */
    public String sessionCookiePath() {
        return basePath() + PUBLIC_PREFIX + "/session";
    }

    public boolean secureCookies() {
        return base().startsWith("https://");
    }

    public String loginSuccess() {
        return base() + "/login?sso=complete";
    }

    public String loginError(SsoError error) {
        return base() + "/login?sso_error=" + error.code();
    }

    private String base() {
        String url = props.getPublicUrl();
        return url == null ? "" : url.trim().replaceAll("/+$", "");
    }

    private String basePath() {
        try {
            String path = URI.create(base()).getPath();
            return path == null ? "" : path.replaceAll("/+$", "");
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }
}
