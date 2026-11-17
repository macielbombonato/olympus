package net.bombonato.olympus.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RoutePathsTest {

    private static final List<String> PUBLIC = List.of("/ui/**", "/.well-known/**", "/actuator/health");

    @ParameterizedTest
    @CsvSource({
            "/api/modules/x/a/b, /api/modules/x/a/b",
            "/api/modules/x//a/./b/, /api/modules/x/a/b",
            "/api/modules/x/%69nternal/routes, /api/modules/x/internal/routes",
            "/api/modules/x/internal;jsessionid=1/routes, /api/modules/x/internal/routes",
            "'', /"
    })
    void canonicalizes(String raw, String expected) {
        assertThat(RoutePaths.canonicalize(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/modules/x/ui/../internal/routes", "/api/modules/x/%2e%2e/secret",
            "/api/modules/x/a%2Finternal", "/api/modules/x/a%5cb", "/api/modules/x/%252e%252e/", "/a\\b"})
    void rejectsAmbiguousPaths(String raw) {
        assertThat(RoutePaths.canonicalize(raw)).isNull();
    }

    @Test
    void stripsPrefix() {
        assertThat(RoutePaths.stripPrefix("/api/modules/x/a/b", "/api/modules/x")).isEqualTo("/a/b");
        assertThat(RoutePaths.stripPrefix("/api/modules/x", "/api/modules/x")).isEqualTo("/");
        assertThat(RoutePaths.stripPrefix("/a/b", "/api/modules/x")).isEqualTo("/a/b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/ui", "/ui/index.html", "/ui/assets/app.js", "/.well-known/module-manifest",
            "/actuator/health"})
    void publicPathsMatch(String path) {
        assertThat(RoutePaths.isPublic(PUBLIC, path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "/tasks", "/uix/a", "/actuator/health/liveness", "/actuator/env", "/api/ui/x"})
    void privatePathsDoNotMatch(String path) {
        assertThat(RoutePaths.isPublic(PUBLIC, path)).isFalse();
    }
}
