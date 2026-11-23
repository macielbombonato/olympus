package net.bombonato.olympus.common.config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.preauth.AbstractPreAuthenticatedProcessingFilter;

import net.bombonato.olympus.common.security.InternalKeyFilter;
import net.bombonato.olympus.common.security.OlympusClaims;
import net.bombonato.olympus.common.security.OlympusJwtConverter;
import net.bombonato.olympus.common.security.PermissionChecker;

/**
 * Turns any servlet service that depends on olympus-common into a stateless JWT resource server
 * validating RS256 tokens against the auth-service JWKS.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(OlympusProperties.class)
@EnableMethodSecurity
public class OlympusSecurityAutoConfiguration {

    private static final List<String> ALWAYS_PUBLIC = List.of(
            "/actuator/health", "/actuator/health/**", "/actuator/info", "/error", "/internal/**");

    @Bean("perm")
    @ConditionalOnMissingBean(name = "perm")
    public PermissionChecker perm() {
        return new PermissionChecker();
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtDecoder jwtDecoder(OlympusProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(props.getJwksUri()).build();
        decoder.setJwtValidator(tokenValidator(props.getIssuer()));
        return decoder;
    }

    /** Issuer + expiry, and never a service token minted for modules (claim {@code svc}). */
    public static OAuth2TokenValidator<Jwt> tokenValidator(String issuer) {
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<Object>(OlympusClaims.SERVICE, Objects::isNull));
    }

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain olympusSecurityFilterChain(HttpSecurity http, OlympusProperties props) throws Exception {
        List<String> open = new ArrayList<>(ALWAYS_PUBLIC);
        open.addAll(props.getPublicPaths());
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new InternalKeyFilter(props.getInternalKey()), AbstractPreAuthenticatedProcessingFilter.class)
                .authorizeHttpRequests(a -> {
                    // nosemgrep: olympus-permit-all-outside-public-paths -- ALWAYS_PUBLIC (health/manifest/JWKS) + the service's explicit publicPaths only.
                    a.requestMatchers(open.toArray(String[]::new)).permitAll();
                    if (!props.getPublicGetPaths().isEmpty()) {
                        // nosemgrep: olympus-permit-all-outside-public-paths -- GET-only public paths declared by the service (e.g. public branding).
                        a.requestMatchers(HttpMethod.GET, props.getPublicGetPaths().toArray(String[]::new)).permitAll();
                    }
                    a.anyRequest().authenticated();
                })
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(new OlympusJwtConverter()))
                        .authenticationEntryPoint((req, res, ex) -> writeProblem(res, HttpStatus.UNAUTHORIZED, "Authentication required")))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> writeProblem(res, HttpStatus.UNAUTHORIZED, "Authentication required"))
                        .accessDeniedHandler((req, res, ex) -> writeProblem(res, HttpStatus.FORBIDDEN, "Access denied")));
        return http.build();
    }

    static void writeProblem(HttpServletResponse res, HttpStatus status, String detail) throws IOException {
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        res.getWriter().write("{\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.value()
                + ",\"detail\":\"" + detail + "\"}");
    }
}
