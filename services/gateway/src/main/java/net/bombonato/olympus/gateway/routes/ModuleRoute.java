package net.bombonato.olympus.gateway.routes;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One enabled module as returned by the registry's {@code GET /internal/routes}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ModuleRoute(String key, String routePrefix, String baseUrl, List<String> publicPaths) {

    public ModuleRoute {
        publicPaths = publicPaths == null ? List.of() : List.copyOf(publicPaths);
    }
}
