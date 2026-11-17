package net.bombonato.olympus.registry.service;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import net.bombonato.olympus.registry.config.ModuleHttpConfig;
import net.bombonato.olympus.registry.domain.HealthStatus;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModuleRepository;

/** Periodically probes {@code baseUrl + healthPath} of every module: 2xx → UP, anything else → DOWN. */
@Component
public class HealthChecker {

    private static final Logger log = LoggerFactory.getLogger(HealthChecker.class);
    private static final int MAX_ERROR_LENGTH = 2000;

    public record Result(HealthStatus status, String error, Instant checkedAt) {
    }

    private final RestClient client;
    private final ModuleRepository repository;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public HealthChecker(@Qualifier(ModuleHttpConfig.MODULE_REST_CLIENT) RestClient client, ModuleRepository repository,
            TransactionTemplate tx) {
        this(client, repository, tx, Clock.systemUTC());
    }

    HealthChecker(RestClient client, ModuleRepository repository, TransactionTemplate tx, Clock clock) {
        this.client = client;
        this.repository = repository;
        this.tx = tx;
        this.clock = clock;
    }

    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "${olympus.registry.health-interval:PT30S}")
    public void checkAll() {
        for (ModuleEntity module : repository.findAll()) {
            try {
                checkAndStore(module);
            } catch (RuntimeException e) {
                log.warn("Health check of module {} failed unexpectedly: {}", module.getKey(), e.getMessage());
            }
        }
    }

    /** Probes the module and persists only the health columns. */
    public Result checkAndStore(ModuleEntity module) {
        Result result = probe(module.getBaseUrl(), module.getHealthPath());
        tx.executeWithoutResult(s -> repository.updateHealth(module.getId(), result.status(), result.checkedAt(),
                result.error()));
        if (result.status() != module.getHealthStatus()) {
            log.info("Module {} health {} → {}{}", module.getKey(), module.getHealthStatus(), result.status(),
                    result.error() == null ? "" : " (" + result.error() + ")");
        }
        return result;
    }

    public Result probe(String baseUrl, String healthPath) {
        Instant now = clock.instant();
        String path = healthPath == null || healthPath.isBlank() ? ModuleEntity.DEFAULT_HEALTH_PATH : healthPath;
        String url = baseUrl + (path.startsWith("/") ? path : "/" + path);
        try {
            int status = client.get().uri(URI.create(url))
                    .exchange((request, response) -> response.getStatusCode().value());
            if (status >= 200 && status < 300) {
                return new Result(HealthStatus.UP, null, now);
            }
            return new Result(HealthStatus.DOWN, truncate("HTTP " + status + " from " + url), now);
        } catch (RestClientException | IllegalArgumentException e) {
            return new Result(HealthStatus.DOWN, truncate(ManifestClient.rootMessage(e)), now);
        }
    }

    private static String truncate(String s) {
        return s.length() <= MAX_ERROR_LENGTH ? s : s.substring(0, MAX_ERROR_LENGTH);
    }
}
