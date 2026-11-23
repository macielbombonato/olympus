package net.bombonato.olympus.sdk.autoconfigure;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.manifest.ModuleManifestController;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.tenant.TenantContextFilter;
import net.bombonato.olympus.sdk.web.ProblemResponses;

/**
 * Stateless JWT resource server for a module: RS256 tokens from the platform JWKS with the expected issuer and
 * audience, the manifest's public paths open, everything else authenticated, the tenant context opened per request,
 * and same-origin framing for the shell iframe. Modules must not declare their own {@link SecurityFilterChain}.
 */
@AutoConfiguration(before = {SecurityAutoConfiguration.class, OAuth2ResourceServerAutoConfiguration.class,
        UserDetailsServiceAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(OlympusModuleProperties.class)
@EnableWebSecurity
@EnableMethodSecurity
public class OlympusModuleSecurityAutoConfiguration {

    /** Open regardless of the manifest: the registry must always read the manifest and health. */
    static final List<String> ALWAYS_PUBLIC = List.of(ModuleManifestController.PATH, "/actuator/health",
            "/actuator/health/**", "/error");

    public static List<String> publicPaths(ModuleManifest manifest) {
        Set<String> paths = new LinkedHashSet<>(manifest.publicPaths());
        paths.addAll(ALWAYS_PUBLIC);
        return List.copyOf(paths);
    }

    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    public JwtDecoder jwtDecoder(OlympusModuleProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(props.getJwksUri()).build();
        decoder.setJwtValidator(tokenValidator(props.getIssuer(), props.getAudience()));
        return decoder;
    }

    public static OAuth2TokenValidator<Jwt> tokenValidator(String issuer, String audience) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)));
    }

    @Bean
    public SecurityFilterChain olympusModuleSecurityFilterChain(HttpSecurity http, ModuleManifest manifest) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h
                        .frameOptions(f -> f.sameOrigin())
                        .contentSecurityPolicy(csp -> csp.policyDirectives("frame-ancestors 'self'")))
                // nosemgrep: olympus-permit-all-outside-public-paths -- only the paths the module manifest declares public (health/manifest).
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(publicPaths(manifest).toArray(String[]::new)).permitAll()
                        .anyRequest().authenticated())
                .addFilterAfter(new TenantContextFilter(), BearerTokenAuthenticationFilter.class)
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(authenticationConverter()))
                        .authenticationEntryPoint((request, response, error) -> ProblemResponses.write(response,
                                HttpStatus.UNAUTHORIZED, "Authentication required", request.getRequestURI())))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, error) -> ProblemResponses.write(response,
                                HttpStatus.UNAUTHORIZED, "Authentication required", request.getRequestURI()))
                        .accessDeniedHandler((request, response, error) -> ProblemResponses.write(response,
                                HttpStatus.FORBIDDEN, "Access denied", request.getRequestURI())));
        return http.build();
    }

    /** Authorities {@code PERM_<key>} (+ {@code ROLE_ROOT}) for tools that read authorities; checks use the principal. */
    static JwtAuthenticationConverter authenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            OlympusPrincipal principal;
            try {
                principal = OlympusPrincipal.fromJwt(jwt);
            } catch (IllegalArgumentException ex) {
                return List.of();
            }
            List<SimpleGrantedAuthority> authorities = new ArrayList<>();
            if (principal.root()) {
                authorities.add(new SimpleGrantedAuthority("ROLE_ROOT"));
            }
            principal.permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority("PERM_" + p)));
            return List.copyOf(authorities);
        });
        return converter;
    }
}
