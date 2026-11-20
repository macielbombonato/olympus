package net.bombonato.olympus.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import net.bombonato.olympus.gateway.config.OlympusSecurityProperties;
import reactor.core.publisher.Mono;

class SecurityHeadersWebFilterTest {

    @Test
    void addsBaselineHeadersAndSkipsHstsByDefault() {
        MockServerWebExchange exchange = exchange();

        filter(false).filter(exchange, ex -> ex.getResponse().setComplete()).block();

        HttpHeaders headers = exchange.getResponse().getHeaders();
        assertThat(headers.getFirst(SecurityHeadersWebFilter.X_CONTENT_TYPE_OPTIONS))
                .isEqualTo(SecurityHeadersWebFilter.NOSNIFF);
        assertThat(headers.getFirst(SecurityHeadersWebFilter.REFERRER_POLICY))
                .isEqualTo(SecurityHeadersWebFilter.REFERRER);
        assertThat(headers.getFirst(SecurityHeadersWebFilter.X_FRAME_OPTIONS))
                .isEqualTo(SecurityHeadersWebFilter.SAMEORIGIN);
        assertThat(headers.getFirst(SecurityHeadersWebFilter.PERMISSIONS_POLICY))
                .isEqualTo(SecurityHeadersWebFilter.PERMISSIONS);
        assertThat(headers.getFirst(SecurityHeadersWebFilter.STRICT_TRANSPORT_SECURITY)).isNull();
        assertThat(filter(false).getOrder()).isEqualTo(SecurityHeadersWebFilter.ORDER);
    }

    @Test
    void doesNotOverrideHeadersAlreadySetDownstream() {
        MockServerWebExchange exchange = exchange();

        filter(true).filter(exchange, ex -> {
            HttpHeaders headers = ex.getResponse().getHeaders();
            headers.set(SecurityHeadersWebFilter.X_CONTENT_TYPE_OPTIONS, "downstream-nosniff");
            headers.set(SecurityHeadersWebFilter.REFERRER_POLICY, "no-referrer");
            headers.set(SecurityHeadersWebFilter.X_FRAME_OPTIONS, "DENY");
            headers.set(SecurityHeadersWebFilter.PERMISSIONS_POLICY, "camera=(self)");
            headers.set(SecurityHeadersWebFilter.STRICT_TRANSPORT_SECURITY, "max-age=60");
            return ex.getResponse().setComplete();
        }).block();

        HttpHeaders headers = exchange.getResponse().getHeaders();
        assertThat(headers.getFirst(SecurityHeadersWebFilter.X_CONTENT_TYPE_OPTIONS)).isEqualTo("downstream-nosniff");
        assertThat(headers.getFirst(SecurityHeadersWebFilter.REFERRER_POLICY)).isEqualTo("no-referrer");
        assertThat(headers.getFirst(SecurityHeadersWebFilter.X_FRAME_OPTIONS)).isEqualTo("DENY");
        assertThat(headers.getFirst(SecurityHeadersWebFilter.PERMISSIONS_POLICY)).isEqualTo("camera=(self)");
        assertThat(headers.getFirst(SecurityHeadersWebFilter.STRICT_TRANSPORT_SECURITY)).isEqualTo("max-age=60");
    }

    @Test
    void hstsIsAddedOnlyWhenEnabled() {
        MockServerWebExchange off = exchange();
        filter(false).filter(off, ex -> ex.getResponse().setComplete()).block();
        assertThat(off.getResponse().getHeaders().getFirst(SecurityHeadersWebFilter.STRICT_TRANSPORT_SECURITY)).isNull();

        MockServerWebExchange on = exchange();
        filter(true).filter(on, ex -> ex.getResponse().setComplete()).block();
        assertThat(on.getResponse().getHeaders().getFirst(SecurityHeadersWebFilter.STRICT_TRANSPORT_SECURITY))
                .isEqualTo(SecurityHeadersWebFilter.HSTS);
        assertThat(on.getResponse().getHeaders().getFirst(SecurityHeadersWebFilter.X_FRAME_OPTIONS))
                .isEqualTo("SAMEORIGIN");
    }

    @Test
    void chainErrorPropagatesWithoutCommittingHeaders() {
        MockServerWebExchange exchange = exchange();
        IllegalStateException boom = new IllegalStateException("upstream");

        assertThatThrownBy(() -> filter(false).filter(exchange, ex -> Mono.error(boom)).block())
                .isSameAs(boom);
        assertThat(exchange.getResponse().getHeaders().getFirst(SecurityHeadersWebFilter.X_CONTENT_TYPE_OPTIONS))
                .isNull();
    }

    @Test
    void yamlDefaultsHstsOffAndProdTurnsItOn() throws IOException {
        assertThat(String.valueOf(property("application.yml", "olympus.security.hsts-enabled")))
                .isEqualTo("${OLYMPUS_HSTS_ENABLED:false}");
        assertThat(String.valueOf(property("application-prod.yml", "olympus.security.hsts-enabled"))).isEqualTo("true");
    }

    @Test
    void actuatorStaysLimitedAndCorsOriginsAreExplicit() throws IOException {
        assertThat(String.valueOf(property("application.yml", "management.endpoints.web.exposure.include")))
                .isEqualTo("health,info");
        String origins = corsOrigins("application.yml");
        assertThat(origins).doesNotContain("*");
        assertThat(origins).contains("http://localhost:3000").contains("http://localhost:5173");
        assertThat(String.valueOf(property("application-prod.yml", "management.endpoint.health.show-details")))
                .isEqualTo("never");
    }

    private static SecurityHeadersWebFilter filter(boolean hstsEnabled) {
        OlympusSecurityProperties properties = new OlympusSecurityProperties();
        properties.setHstsEnabled(hstsEnabled);
        return new SecurityHeadersWebFilter(properties);
    }

    private static MockServerWebExchange exchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/api/modules/example/ui/index.html"));
    }

    private static Object property(String resource, String key) throws IOException {
        for (PropertySource<?> source : new YamlPropertySourceLoader().load(resource, new ClassPathResource(resource))) {
            Object value = source.getProperty(key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String corsOrigins(String resource) throws IOException {
        StringBuilder keys = new StringBuilder();
        for (PropertySource<?> source : new YamlPropertySourceLoader().load(resource, new ClassPathResource(resource))) {
            if (source instanceof org.springframework.core.env.EnumerablePropertySource<?> enumerable) {
                for (String key : enumerable.getPropertyNames()) {
                    if (key.contains("allowed-origins") || key.contains("cors")) {
                        keys.append(key).append('=').append(source.getProperty(key)).append('\n');
                    }
                }
            }
        }
        assertThat(keys.toString()).isNotBlank();
        String line = keys.toString().lines().filter(l -> l.contains("allowed-origins")).findFirst().orElse("");
        return line.substring(line.indexOf('=') + 1);
    }
}
