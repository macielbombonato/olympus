package net.bombonato.olympus.auth.backup;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.security.ActiveKey;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.auth.support.Texts;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.web.ApiException;

/**
 * Mints the short-lived service tokens core-service presents to a module's backup endpoints. Internal only
 * ({@code X-Internal-Key}); the token is bound to one module audience and one backup scope and grants nothing on the
 * platform itself.
 */
@RestController
@RequestMapping("/internal/service-tokens")
public class ServiceTokenController {

    public static final String SERVICE = "olympus-backup";
    public static final Set<String> SCOPES = Set.of("backup:export", "backup:import");
    public static final Duration TTL = Duration.ofMinutes(15);
    static final UUID SUBJECT = UUID.nameUUIDFromBytes(SERVICE.getBytes(StandardCharsets.UTF_8));
    private static final Pattern AUDIENCE = Pattern.compile("^module:[a-z][a-z0-9-]{1,39}$");

    public record ServiceTokenRequest(String audience, String scope) {
    }

    public record ServiceTokenResponse(String token, Instant expiresAt) {
    }

    private final SigningKeyProvider keys;
    private final JwtService jwt;
    private final TenantRepository tenants;
    private final AuthProperties props;
    private final OlympusProperties olympus;
    private final Clock clock;

    @Autowired
    public ServiceTokenController(SigningKeyProvider keys, JwtService jwt, TenantRepository tenants,
            AuthProperties props, OlympusProperties olympus) {
        this(keys, jwt, tenants, props, olympus, Clock.systemUTC());
    }

    ServiceTokenController(SigningKeyProvider keys, JwtService jwt, TenantRepository tenants, AuthProperties props,
            OlympusProperties olympus, Clock clock) {
        this.keys = keys;
        this.jwt = jwt;
        this.tenants = tenants;
        this.props = props;
        this.olympus = olympus;
        this.clock = clock;
    }

    @PostMapping
    @Transactional(readOnly = true)
    public ServiceTokenResponse issue(@RequestBody ServiceTokenRequest request) {
        if (request == null || request.audience() == null || !AUDIENCE.matcher(request.audience()).matches()) {
            throw ApiException.badRequest("audience must be module:<module-key>");
        }
        if (request.scope() == null || !SCOPES.contains(request.scope())) {
            throw ApiException.badRequest("scope must be one of " + SCOPES);
        }
        String key = Texts.lower(props.getDefaultTenant());
        Tenant tenant = tenants.findByKey(key == null ? "default" : key)
                .or(() -> tenants.findAll().stream().findFirst())
                .orElseThrow(() -> ApiException.conflict("No tenant exists yet"));
        Instant now = clock.instant();
        ActiveKey active = keys.current();
        String token = jwt.issueService(new JwtService.ServiceClaims(SUBJECT, SERVICE, request.scope(),
                request.audience(), tenant.getKey(), tenant.getId(), olympus.getIssuer(), now, TTL),
                active.privateKey(), active.kid());
        return new ServiceTokenResponse(token, now.plus(TTL));
    }
}
