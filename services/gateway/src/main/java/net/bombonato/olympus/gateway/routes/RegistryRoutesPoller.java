package net.bombonato.olympus.gateway.routes;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import net.bombonato.olympus.gateway.config.OlympusGatewayProperties;
import net.bombonato.olympus.gateway.web.InternalKey;
import reactor.core.publisher.Mono;

/**
 * Polls {@code ${OLYMPUS_REGISTRY_URL}/internal/routes} (at startup and every {@code OLYMPUS_ROUTES_REFRESH}) and
 * publishes {@link RefreshRoutesEvent} when the module routes change. While the registry is unreachable the last
 * good snapshot keeps serving traffic and failures are logged once per outage.
 */
@Component
public class RegistryRoutesPoller {

    private static final Logger log = LoggerFactory.getLogger(RegistryRoutesPoller.class);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final ParameterizedTypeReference<List<ModuleRoute>> ROUTE_LIST = new ParameterizedTypeReference<>() {
    };

    private final WebClient client;
    private final RoutesSnapshot snapshot;
    private final ApplicationEventPublisher publisher;
    private final String internalKey;
    private final AtomicBoolean registryDown = new AtomicBoolean(false);

    public RegistryRoutesPoller(WebClient.Builder builder, RoutesSnapshot snapshot, ApplicationEventPublisher publisher,
            OlympusGatewayProperties props) {
        this.client = builder.baseUrl(props.getRegistryUrl()).build();
        this.snapshot = snapshot;
        this.publisher = publisher;
        this.internalKey = props.getInternalKey();
    }

    @Scheduled(initialDelay = 0, fixedDelayString = "${olympus.routes-refresh:PT10S}")
    public void poll() {
        try {
            refresh().onErrorResume(e -> Mono.empty()).block(REQUEST_TIMEOUT.plusSeconds(5));
        } catch (RuntimeException e) {
            log.debug("Route poll aborted: {}", e.getMessage());
        }
    }

    /** Fetches the routes now; emits {@code true} when the snapshot changed (and a refresh event was published). */
    public Mono<Boolean> refresh() {
        return client.get().uri("/internal/routes")
                .header(InternalKey.HEADER, internalKey)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .bodyToMono(ROUTE_LIST)
                .defaultIfEmpty(List.of())
                .timeout(REQUEST_TIMEOUT)
                .map(this::apply)
                .doOnError(this::onFailure);
    }

    boolean apply(List<ModuleRoute> routes) {
        if (registryDown.compareAndSet(true, false)) {
            log.info("Registry reachable again; module routes refreshed");
        }
        boolean changed = snapshot.update(routes);
        if (changed) {
            log.info("Module routes changed: {}", snapshot.routes().stream()
                    .map(r -> r.key() + "→" + r.baseUrl()).toList());
            publisher.publishEvent(new RefreshRoutesEvent(this));
        }
        return changed;
    }

    private void onFailure(Throwable e) {
        if (registryDown.compareAndSet(false, true)) {
            log.warn("Could not load module routes from registry ({}); keeping last known {} route(s), will retry",
                    e.getMessage(), snapshot.routes().size());
        } else {
            log.debug("Registry still unreachable: {}", e.getMessage());
        }
    }
}
