package net.bombonato.olympus.gateway.routes;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.stereotype.Component;

import reactor.core.publisher.Flux;

/**
 * One route per enabled module, rebuilt from {@link RoutesSnapshot} whenever the gateway's caching route locator
 * is refreshed (via {@code RefreshRoutesEvent} published by {@link RegistryRoutesPoller}).
 */
@Component
public class ModuleRouteLocator implements RouteLocator {

    private static final Logger log = LoggerFactory.getLogger(ModuleRouteLocator.class);

    private final RoutesSnapshot snapshot;

    public ModuleRouteLocator(RoutesSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    @Override
    public Flux<Route> getRoutes() {
        return Flux.fromIterable(snapshot.routes()).concatMap(m -> {
            try {
                return Flux.just(RouteFactory.moduleRoute(m));
            } catch (RuntimeException e) {
                log.warn("Skipping module route {}: {}", m.key(), e.getMessage());
                return Flux.empty();
            }
        });
    }
}
