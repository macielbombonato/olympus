package net.bombonato.olympus.registry.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** Locks the registry actuator surface: health and info only, no secret details in prod. */
class RegistryActuatorExposureContractTest {

    @Test
    void onlyHealthAndInfoAreExposed() throws IOException {
        assertThat(String.valueOf(property("application.yml", "management.endpoints.web.exposure.include")))
                .isEqualTo("health,info");
        assertThat(String.valueOf(property("application-prod.yml", "management.endpoint.health.show-details")))
                .isEqualTo("never");
        assertThat(corsOriginValues("application.yml")).doesNotContain("*");
        assertThat(corsOriginValues("application-prod.yml")).doesNotContain("*");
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

    private static String corsOriginValues(String resource) throws IOException {
        StringBuilder values = new StringBuilder();
        for (PropertySource<?> source : new YamlPropertySourceLoader().load(resource, new ClassPathResource(resource))) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                for (String key : enumerable.getPropertyNames()) {
                    if (key.contains("allowed-origins") || key.contains("allowedOrigins")) {
                        values.append(source.getProperty(key));
                    }
                }
            }
        }
        return values.toString();
    }
}
