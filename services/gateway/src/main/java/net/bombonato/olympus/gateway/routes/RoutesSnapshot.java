package net.bombonato.olympus.gateway.routes;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Last good list of module routes received from the registry. Entries are sanitised (invalid key/prefix/URL and
 * duplicate prefixes are dropped) and sorted so equality reflects a real routing change.
 */
@Component
public class RoutesSnapshot {

    private static final Logger log = LoggerFactory.getLogger(RoutesSnapshot.class);
    static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");

    private final AtomicReference<List<ModuleRoute>> routes = new AtomicReference<>(List.of());
    private volatile Instant lastUpdatedAt;

    public List<ModuleRoute> routes() {
        return routes.get();
    }

    public Instant lastUpdatedAt() {
        return lastUpdatedAt;
    }

    /** Replaces the snapshot; returns {@code true} when the effective routes changed. */
    public boolean update(List<ModuleRoute> incoming) {
        List<ModuleRoute> next = sanitize(incoming);
        lastUpdatedAt = Instant.now();
        List<ModuleRoute> previous = routes.getAndSet(next);
        return !previous.equals(next);
    }

    static List<ModuleRoute> sanitize(List<ModuleRoute> incoming) {
        if (incoming == null) {
            return List.of();
        }
        List<ModuleRoute> sorted = new ArrayList<>(incoming.stream()
                .filter(RoutesSnapshot::isValid)
                .map(r -> new ModuleRoute(r.key(), r.routePrefix(), stripTrailingSlash(r.baseUrl()),
                        r.publicPaths().stream().filter(p -> p != null && p.startsWith("/")).distinct().sorted()
                                .toList()))
                .sorted(Comparator.comparing(ModuleRoute::key))
                .toList());
        Set<String> prefixes = new HashSet<>();
        Set<String> keys = new HashSet<>();
        sorted.removeIf(r -> {
            boolean duplicate = !prefixes.add(r.routePrefix()) || !keys.add(r.key());
            if (duplicate) {
                log.warn("Ignoring module route {} with duplicate key or prefix '{}'", r.key(), r.routePrefix());
            }
            return duplicate;
        });
        return List.copyOf(sorted);
    }

    static boolean isValid(ModuleRoute r) {
        if (r == null || r.key() == null || r.routePrefix() == null || r.baseUrl() == null
                || !KEY_PATTERN.matcher(r.key()).matches() || !KEY_PATTERN.matcher(r.routePrefix()).matches()) {
            log.warn("Ignoring invalid module route {}", r);
            return false;
        }
        try {
            URI uri = URI.create(r.baseUrl());
            boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            if (!http || uri.getHost() == null) {
                log.warn("Ignoring module route {} with non-http baseUrl {}", r.key(), r.baseUrl());
                return false;
            }
            return true;
        } catch (IllegalArgumentException e) {
            log.warn("Ignoring module route {} with invalid baseUrl {}", r.key(), r.baseUrl());
            return false;
        }
    }

    private static String stripTrailingSlash(String s) {
        String out = s;
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }
}
