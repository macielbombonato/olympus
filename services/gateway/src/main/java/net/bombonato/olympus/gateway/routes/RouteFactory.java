package net.bombonato.olympus.gateway.routes;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

import org.springframework.cloud.gateway.filter.OrderedGatewayFilter;
import org.springframework.cloud.gateway.filter.factory.RewritePathGatewayFilterFactory;
import org.springframework.cloud.gateway.handler.predicate.PathRoutePredicateFactory;
import org.springframework.cloud.gateway.route.Route;

/**
 * Builds "strip-prefix" routes: {@code <publicPrefix>/**} → {@code <target>/**}. A path in the target base URL
 * (e.g. {@code http://host:8090/ctx}) is preserved by the rewrite, since gateway route URIs only keep the origin.
 */
public final class RouteFactory {

    public static final String MODULE_ROUTE_PREFIX = "module:";
    public static final String MODULES_PATH = "/api/modules/";

    /** Public path prefix stripped by the route (e.g. {@code /api/auth}). */
    public static final String META_PREFIX = "olympus.prefix";
    /** Module key (module routes only). */
    public static final String META_MODULE = "olympus.module";
    /** Module public paths, relative to the module (module routes only). */
    public static final String META_PUBLIC_PATHS = "olympus.publicPaths";

    static final int STATIC_ROUTE_ORDER = 0;
    static final int MODULE_ROUTE_ORDER = 10;
    static final int REWRITE_FILTER_ORDER = 1;

    private static final PathRoutePredicateFactory PATH = new PathRoutePredicateFactory();
    private static final RewritePathGatewayFilterFactory REWRITE = new RewritePathGatewayFilterFactory();

    private RouteFactory() {
    }

    public static Route staticRoute(String id, String publicPrefix, String targetUrl) {
        return build(id, publicPrefix, targetUrl, STATIC_ROUTE_ORDER, Map.of(META_PREFIX, publicPrefix));
    }

    public static Route moduleRoute(ModuleRoute m) {
        String prefix = modulePrefix(m.routePrefix());
        return build(MODULE_ROUTE_PREFIX + m.key(), prefix, m.baseUrl(), MODULE_ROUTE_ORDER,
                Map.of(META_PREFIX, prefix, META_MODULE, m.key(), META_PUBLIC_PATHS, m.publicPaths()));
    }

    public static String modulePrefix(String routePrefix) {
        return MODULES_PATH + routePrefix;
    }

    public static boolean isModuleRoute(Route route) {
        return route != null && route.getId().startsWith(MODULE_ROUTE_PREFIX);
    }

    /** Regex used by the rewrite filter: {@code /api/x}, {@code /api/x/} and {@code /api/x/a/b}. */
    static String rewriteRegexp(String publicPrefix) {
        return "^" + publicPrefix + "/?(?<rest>.*)$";
    }

    static String rewriteReplacement(String basePath) {
        return Matcher.quoteReplacement(basePath) + "/${rest}";
    }

    private static Route build(String id, String publicPrefix, String targetUrl, int order, Map<String, Object> meta) {
        URI target = URI.create(targetUrl);
        String basePath = target.getRawPath() == null ? "" : target.getRawPath().replaceAll("/+$", "");
        return Route.async()
                .id(id)
                .uri(origin(target))
                .order(order)
                .asyncPredicate(PATH.applyAsync(new PathRoutePredicateFactory.Config()
                        .setPatterns(List.of(publicPrefix + "/**"))))
                .filter(new OrderedGatewayFilter(REWRITE.apply(new RewritePathGatewayFilterFactory.Config()
                        .setRegexp(rewriteRegexp(publicPrefix))
                        .setReplacement(rewriteReplacement(basePath))), REWRITE_FILTER_ORDER))
                .metadata(meta)
                .build();
    }

    private static URI origin(URI target) {
        try {
            return new URI(target.getScheme(), null, target.getHost(), target.getPort(), null, null, null);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid route target " + target, e);
        }
    }
}
