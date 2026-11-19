package net.bombonato.olympus.sdk.platform;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import net.bombonato.olympus.sdk.security.CurrentUser;
import net.bombonato.olympus.sdk.tenant.TenantContext;

/**
 * {@link PlatformClient} backed by auth-service {@code GET /me} on the internal Docker URL, forwarding the caller's
 * bearer token. Responses are cached per token for a short TTL and must match the token's tenant.
 */
public class HttpPlatformClient implements PlatformClient {

    static final int MAX_ENTRIES = 1_000;

    private final RestClient client;
    private final Duration ttl;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public HttpPlatformClient(RestClient client, Duration ttl, Clock clock) {
        this.client = client;
        this.ttl = ttl;
        this.clock = clock;
    }

    @Override
    public TenantInfo currentTenant() {
        return currentUser().tenant();
    }

    @Override
    public UserProfile currentUser() {
        String token = CurrentUser.token().orElseThrow(() -> new AccessDeniedException("Access denied"));
        UUID tenantId = TenantContext.requireTenantId();
        String key = hash(token);
        Instant now = clock.instant();
        Cached cached = cache.get(key);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.profile();
        }
        UserProfile profile = fetch(token);
        if (profile.tenant() == null || !tenantId.equals(profile.tenant().id())) {
            throw new PlatformUnavailableException("auth-service returned a tenant that does not match the token");
        }
        evictIfFull(now);
        cache.put(key, new Cached(profile, now.plus(ttl)));
        return profile;
    }

    private UserProfile fetch(String token) {
        MeResponse me;
        try {
            me = client.get().uri("/me")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(MeResponse.class);
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED) || ex.getStatusCode().isSameCodeAs(HttpStatus.FORBIDDEN)) {
                throw new AccessDeniedException("The platform rejected the caller");
            }
            throw new PlatformUnavailableException("auth-service answered " + ex.getStatusCode(), ex);
        } catch (RestClientException ex) {
            throw new PlatformUnavailableException("auth-service is unavailable", ex);
        }
        if (me == null || me.id() == null) {
            throw new PlatformUnavailableException("auth-service returned an empty profile");
        }
        TenantInfo tenant = me.tenant() == null ? null
                : new TenantInfo(me.tenant().id(), me.tenant().key(), me.tenant().name(), me.tenant().appName(),
                        me.tenant().paletteId());
        List<String> groups = me.groups() == null ? List.of()
                : me.groups().stream().map(GroupRef::name).filter(Objects::nonNull).toList();
        return new UserProfile(me.id(), me.username(), me.name(), me.email(), me.locale(), me.avatarFileId(),
                me.root(), me.permissions() == null ? List.of() : List.copyOf(me.permissions()), groups, tenant);
    }

    private void evictIfFull(Instant now) {
        if (cache.size() < MAX_ENTRIES) {
            return;
        }
        cache.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
        if (cache.size() >= MAX_ENTRIES) {
            cache.clear();
        }
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record Cached(UserProfile profile, Instant expiresAt) {
    }

    record GroupRef(UUID id, String name) {
    }

    record MeTenant(UUID id, String key, String name, String appName, String paletteId) {
    }

    record MeResponse(UUID id, String username, String name, String email, String locale, UUID avatarFileId,
            boolean root, List<String> permissions, List<GroupRef> groups, MeTenant tenant) {
    }
}
