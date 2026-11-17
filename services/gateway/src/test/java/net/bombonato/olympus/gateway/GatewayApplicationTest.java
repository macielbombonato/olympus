package net.bombonato.olympus.gateway;

import java.net.NetworkInterface;
import java.net.SocketException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Full Spring Boot startup (no upstreams running): context loads and the gateway serves its own actuator. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "olympus.registry-url=http://127.0.0.1:1",
        "olympus.jwks-uri=http://127.0.0.1:1/.well-known/jwks.json",
        "olympus.internal-key=test-key",
        "olympus.routes-refresh=PT1H"
})
@AutoConfigureWebTestClient(timeout = "PT20S")
@EnabledIf(value = "networkInterfacesAvailable",
        disabledReason = "Spring Cloud Commons enumerates network interfaces at startup; not permitted in this sandbox")
class GatewayApplicationTest {

    static boolean networkInterfacesAvailable() {
        try {
            NetworkInterface.getNetworkInterfaces();
            return true;
        } catch (SocketException | RuntimeException e) {
            return false;
        }
    }

    @Autowired
    WebTestClient client;

    @Test
    void actuatorHealthIsServedByTheGatewayItself() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
        client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }

    @Test
    void sensitiveActuatorEndpointsAreNotExposed() {
        client.get().uri("/actuator/env").exchange().expectStatus().isNotFound();
        client.get().uri("/actuator/gateway/routes").exchange().expectStatus().isNotFound();
    }
}
