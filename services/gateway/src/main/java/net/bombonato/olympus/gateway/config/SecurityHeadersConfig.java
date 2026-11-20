package net.bombonato.olympus.gateway.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@link OlympusSecurityProperties} for {@code SecurityHeadersWebFilter}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OlympusSecurityProperties.class)
public class SecurityHeadersConfig {
}
