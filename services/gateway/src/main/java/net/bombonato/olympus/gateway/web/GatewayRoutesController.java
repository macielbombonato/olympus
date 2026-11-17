package net.bombonato.olympus.gateway.web;

import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.gateway.config.OlympusGatewayProperties;
import net.bombonato.olympus.gateway.routes.ModuleRoute;
import net.bombonato.olympus.gateway.routes.RegistryRoutesPoller;
import net.bombonato.olympus.gateway.routes.RouteFactory;
import net.bombonato.olympus.gateway.routes.RoutesSnapshot;
import reactor.core.publisher.Mono;

/** Operational endpoints (internal key required): inspect and force-refresh dynamic module routes. */
@RestController
@RequestMapping("/gateway/routes")
public class GatewayRoutesController {

    public record RouteView(String id, String key, String path, String uri, List<String> publicPaths) {

        static RouteView of(ModuleRoute r) {
            return new RouteView(RouteFactory.MODULE_ROUTE_PREFIX + r.key(), r.key(),
                    RouteFactory.modulePrefix(r.routePrefix()) + "/**", r.baseUrl(), r.publicPaths());
        }
    }

    public record RoutesView(Instant lastUpdatedAt, Boolean changed, List<RouteView> routes) {
    }

    private final RoutesSnapshot snapshot;
    private final RegistryRoutesPoller poller;
    private final String internalKey;

    public GatewayRoutesController(RoutesSnapshot snapshot, RegistryRoutesPoller poller,
            OlympusGatewayProperties props) {
        this.snapshot = snapshot;
        this.poller = poller;
        this.internalKey = props.getInternalKey();
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(name = InternalKey.HEADER, required = false) String key) {
        if (!InternalKey.matches(internalKey, key)) {
            return forbidden();
        }
        return ResponseEntity.ok(view(null));
    }

    @PostMapping("/refresh")
    public Mono<ResponseEntity<?>> refresh(@RequestHeader(name = InternalKey.HEADER, required = false) String key) {
        if (!InternalKey.matches(internalKey, key)) {
            return Mono.just(forbidden());
        }
        return poller.refresh()
                .<ResponseEntity<?>>map(changed -> ResponseEntity.ok(view(changed)))
                .onErrorResume(e -> Mono.just(problem(HttpStatus.BAD_GATEWAY,
                        "Could not load routes from registry: " + e.getMessage())));
    }

    private RoutesView view(Boolean changed) {
        return new RoutesView(snapshot.lastUpdatedAt(), changed,
                snapshot.routes().stream().map(RouteView::of).toList());
    }

    private static ResponseEntity<?> forbidden() {
        return problem(HttpStatus.FORBIDDEN, "Invalid internal key");
    }

    private static ResponseEntity<?> problem(HttpStatus status, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        return ResponseEntity.status(status).body(pd);
    }
}
