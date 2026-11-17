package net.bombonato.olympus.gateway.config;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

import net.bombonato.olympus.gateway.routes.RouteFactory;
import reactor.core.publisher.Flux;

/** Static platform routes and the JWT decoder used for module edge authentication. */
@Configuration(proxyBeanMethods = false)
public class GatewayRoutesConfig {

    public static final String AUTH_PREFIX = "/api/auth";
    public static final String REGISTRY_PREFIX = "/api/registry";
    public static final String CORE_PREFIX = "/api/core";

    @Bean
    public RouteLocator platformRoutes(OlympusGatewayProperties props) {
        return () -> Flux.just(
                RouteFactory.staticRoute("auth", AUTH_PREFIX, props.getAuthUrl()),
                RouteFactory.staticRoute("registry", REGISTRY_PREFIX, props.getRegistryUrl()),
                RouteFactory.staticRoute("core", CORE_PREFIX, props.getCoreUrl()));
    }

    /** JWKS is fetched lazily (first token), so the gateway starts even when auth-service is not up yet. */
    @Bean
    public ReactiveJwtDecoder reactiveJwtDecoder(OlympusGatewayProperties props) {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(props.getJwksUri()).build();
        OAuth2TokenValidator<Jwt> validator = JwtValidators.createDefaultWithIssuer(props.getIssuer());
        decoder.setJwtValidator(validator);
        return decoder;
    }
}
