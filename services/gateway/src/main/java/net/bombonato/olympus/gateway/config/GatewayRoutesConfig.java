package net.bombonato.olympus.gateway.config;

import java.util.Objects;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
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
    public static final String SERVICE_TOKEN_CLAIM = "svc";

    @Bean
    public RouteLocator platformRoutes(OlympusGatewayProperties props) {
        return () -> Flux.just(
                RouteFactory.staticRoute("auth", AUTH_PREFIX, props.getAuthUrl()),
                RouteFactory.staticRoute("registry", REGISTRY_PREFIX, props.getRegistryUrl()),
                RouteFactory.staticRoute("core", CORE_PREFIX, props.getCoreUrl()));
    }

    /** Issuer + expiry; service tokens minted for module backup calls (claim {@code svc}) never pass the edge. */
    public static OAuth2TokenValidator<Jwt> tokenValidator(String issuer) {
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<Object>(SERVICE_TOKEN_CLAIM, Objects::isNull));
    }

    /** JWKS is fetched lazily (first token), so the gateway starts even when auth-service is not up yet. */
    @Bean
    public ReactiveJwtDecoder reactiveJwtDecoder(OlympusGatewayProperties props) {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(props.getJwksUri()).build();
        decoder.setJwtValidator(tokenValidator(props.getIssuer()));
        return decoder;
    }
}
