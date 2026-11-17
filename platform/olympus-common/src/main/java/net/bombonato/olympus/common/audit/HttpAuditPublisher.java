package net.bombonato.olympus.common.audit;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.InternalKeyFilter;

/** Fire-and-forget delivery of audit events to core-service; failures are logged, never propagated. */
public class HttpAuditPublisher implements AuditPublisher, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(HttpAuditPublisher.class);

    private final RestClient client;
    private final OlympusProperties props;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public HttpAuditPublisher(RestClient.Builder builder, OlympusProperties props) {
        this.props = props;
        this.client = builder.baseUrl(props.getCoreUrl()).build();
    }

    @Override
    public void publish(AuditEvent event) {
        if (!props.isAuditEnabled()) {
            return;
        }
        executor.submit(() -> {
            try {
                client.post().uri("/internal/audit")
                        .header(InternalKeyFilter.HEADER, props.getInternalKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(event)
                        .retrieve()
                        .toBodilessEntity();
            } catch (RuntimeException ex) {
                log.warn("Could not deliver audit event {} {} {}: {}", event.entity(), event.entityId(), event.action(),
                        ex.getMessage());
            }
        });
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
