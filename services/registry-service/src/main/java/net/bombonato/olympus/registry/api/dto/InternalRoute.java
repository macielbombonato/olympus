package net.bombonato.olympus.registry.api.dto;

import java.util.List;

/** Gateway routing entry ({@code GET /internal/routes}). */
public record InternalRoute(String key, String routePrefix, String baseUrl, List<String> publicPaths) {
}
