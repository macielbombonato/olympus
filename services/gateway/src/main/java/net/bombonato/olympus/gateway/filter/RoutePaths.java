package net.bombonato.olympus.gateway.filter;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriUtils;

import net.bombonato.olympus.gateway.routes.RouteFactory;

/**
 * Computes the downstream (post-rewrite) path of a proxied request in a canonical form, so security decisions
 * match what the target service will actually see after decoding and dot-segment normalisation.
 */
public final class RoutePaths {

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private RoutePaths() {
    }

    /**
     * Canonical form of a raw request path: percent-decoded, {@code ;params} stripped, empty and {@code .} segments
     * removed. Returns {@code null} for ambiguous paths (dot-dot segments, encoded slashes/backslashes, double
     * encoding) which must be rejected.
     */
    public static String canonicalize(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return "/";
        }
        String lower = rawPath.toLowerCase(Locale.ROOT);
        if (lower.contains("%2f") || lower.contains("%5c") || lower.contains("%25") || rawPath.indexOf('\\') >= 0) {
            return null;
        }
        String decoded;
        try {
            decoded = UriUtils.decode(rawPath, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (decoded.indexOf('\\') >= 0 || decoded.indexOf('\0') >= 0) {
            return null;
        }
        List<String> segments = new ArrayList<>();
        for (String segment : decoded.split("/")) {
            int semicolon = segment.indexOf(';');
            String s = semicolon >= 0 ? segment.substring(0, semicolon) : segment;
            if (s.isEmpty() || s.equals(".")) {
                continue;
            }
            if (s.equals("..")) {
                return null;
            }
            segments.add(s);
        }
        return "/" + String.join("/", segments);
    }

    /** Path as received by the gateway, before any rewrite filter ran. */
    public static String originalRawPath(ServerWebExchange exchange) {
        Set<URI> originals = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ORIGINAL_REQUEST_URL_ATTR);
        if (originals != null && !originals.isEmpty()) {
            return originals.iterator().next().getRawPath();
        }
        return exchange.getRequest().getURI().getRawPath();
    }

    /** {@code /api/modules/x/a/b} with prefix {@code /api/modules/x} → {@code /a/b}; both canonical. */
    public static String stripPrefix(String canonicalPath, String prefix) {
        if (canonicalPath.equals(prefix)) {
            return "/";
        }
        if (canonicalPath.startsWith(prefix + "/")) {
            return canonicalPath.substring(prefix.length());
        }
        return canonicalPath;
    }

    /**
     * Downstream path (relative to the target service) for a request matched to {@code route}; {@code null} when
     * the path is ambiguous and must be rejected.
     */
    public static String downstreamPath(ServerWebExchange exchange, Route route) {
        String canonical = canonicalize(originalRawPath(exchange));
        if (canonical == null) {
            return null;
        }
        Object prefix = route.getMetadata().get(RouteFactory.META_PREFIX);
        return prefix instanceof String p ? stripPrefix(canonical, p) : canonical;
    }

    @SuppressWarnings("unchecked")
    public static List<String> publicPaths(Route route) {
        Object value = route.getMetadata().get(RouteFactory.META_PUBLIC_PATHS);
        return value instanceof List<?> list ? (List<String>) list : List.of();
    }

    /** Ant-style match of a module-relative path against the module's declared public paths. */
    public static boolean isPublic(List<String> publicPaths, String path) {
        for (String pattern : publicPaths) {
            if (pattern != null && MATCHER.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }
}
