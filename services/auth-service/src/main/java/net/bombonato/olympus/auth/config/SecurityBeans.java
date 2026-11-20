package net.bombonato.olympus.auth.config;

import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import com.nimbusds.jwt.SignedJWT;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.LoginAttemptLimiter;
import net.bombonato.olympus.auth.security.PermissionResolver;
import net.bombonato.olympus.auth.security.PrivilegeGuard;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;

@Configuration
public class SecurityBeans {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public JwtService jwtService() {
        return new JwtService();
    }

    @Bean
    public PermissionResolver permissionResolver() {
        return new PermissionResolver();
    }

    @Bean
    public PrivilegeGuard privilegeGuard() {
        return new PrivilegeGuard();
    }

    @Bean
    public LoginAttemptLimiter loginAttemptLimiter(LoginSecurityProperties login) {
        return new LoginAttemptLimiter(login.getMaxAttempts(), login.getWindow(), login.getMaxKeys(), Clock.systemUTC());
    }

    @Bean
    public CryptoService cryptoService(AuthProperties props, StartupGuard guard) {
        Objects.requireNonNull(guard);
        return new CryptoService(props.getEncryptionKey());
    }

    /**
     * Local public keys, so auth-service does not call its own JWKS over HTTP.
     * Issuer check is the shared validator from olympus-common.
     */
    @Bean
    public JwtDecoder jwtDecoder(SigningKeyProvider keys, OlympusProperties olympus) {
        OAuth2TokenValidator<Jwt> validator = OlympusSecurityAutoConfiguration.tokenValidator(olympus.getIssuer());
        ConcurrentHashMap<String, JwtDecoder> cache = new ConcurrentHashMap<>();
        return token -> {
            String kid;
            try {
                kid = SignedJWT.parse(token).getHeader().getKeyID();
            } catch (java.text.ParseException ex) {
                throw new BadJwtException("Malformed token", ex);
            }
            if (kid == null || kid.isBlank()) {
                throw new BadJwtException("Missing kid");
            }
            JwtDecoder decoder = cache.computeIfAbsent(kid, id -> {
                var publicKey = keys.findPublic(id).orElseThrow(() -> new BadJwtException("Unknown signing key"));
                NimbusJwtDecoder built = NimbusJwtDecoder.withPublicKey(publicKey).build();
                built.setJwtValidator(validator);
                return built;
            });
            return decoder.decode(token);
        };
    }
}
