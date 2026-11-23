package net.bombonato.olympus.sdk.testing;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

import net.bombonato.olympus.sdk.security.OlympusClaims;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;

/**
 * Fake Olympus JWT claims builder for module tests. Produces matching {@link Jwt} and {@link OlympusPrincipal}
 * instances without running auth-service.
 */
public record PrincipalClaims(
        UUID userId,
        String username,
        String name,
        String email,
        UUID tenantId,
        String tenantKey,
        boolean root,
        Set<String> permissions,
        List<String> groups,
        String locale,
        String issuer,
        List<String> audience) {

    public PrincipalClaims {
        permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        groups = groups == null ? List.of() : List.copyOf(groups);
        audience = audience == null ? List.of(OlympusClaims.AUDIENCE) : List.copyOf(audience);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static PrincipalClaims user(UUID tenantId, String... permissions) {
        return builder().tenantId(tenantId).permissions(permissions).build();
    }

    public static PrincipalClaims root(UUID tenantId) {
        return builder().tenantId(tenantId).root(true).groups(List.of("Root Group")).build();
    }

    public OlympusPrincipal toPrincipal() {
        return new OlympusPrincipal(userId, username, name, email, tenantId, tenantKey, root, permissions, groups,
                locale);
    }

    public Jwt toJwt() {
        Instant now = Instant.now();
        Jwt.Builder jwt = Jwt.withTokenValue("test-token-" + userId)
                .header("alg", "RS256")
                .subject(userId.toString())
                .issuer(issuer)
                .audience(audience)
                .issuedAt(now)
                .expiresAt(now.plusSeconds(900))
                .claim(OlympusClaims.USERNAME, username)
                .claim(OlympusClaims.NAME, name)
                .claim(OlympusClaims.EMAIL, email)
                .claim(OlympusClaims.ROOT, root)
                .claim(OlympusClaims.PERMISSIONS, permissions.stream().sorted().toList())
                .claim(OlympusClaims.GROUPS, groups)
                .claim(OlympusClaims.LOCALE, locale);
        if (tenantId != null) {
            jwt.claim(OlympusClaims.TENANT_ID, tenantId.toString());
        }
        if (tenantKey != null) {
            jwt.claim(OlympusClaims.TENANT, tenantKey);
        }
        return jwt.build();
    }

    public static final class Builder {
        private UUID userId = OlympusTestTokens.USER_ADA;
        private String username = "ada";
        private String name = "Ada Lovelace";
        private String email = "ada@olympus.local";
        private UUID tenantId = OlympusTestTokens.TENANT_A;
        private String tenantKey = "tenant-a";
        private boolean root;
        private Set<String> permissions = new LinkedHashSet<>();
        private List<String> groups = List.of();
        private String locale = "en";
        private String issuer = "olympus";
        private List<String> audience = List.of(OlympusClaims.AUDIENCE);

        private Builder() {
        }

        public Builder userId(UUID userId) {
            this.userId = userId;
            return this;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder email(String email) {
            this.email = email;
            return this;
        }

        public Builder tenantId(UUID tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder tenantKey(String tenantKey) {
            this.tenantKey = tenantKey;
            return this;
        }

        public Builder root(boolean root) {
            this.root = root;
            return this;
        }

        public Builder permissions(String... permissions) {
            this.permissions = permissions == null ? Set.of() : Set.of(permissions);
            return this;
        }

        public Builder permissions(Set<String> permissions) {
            this.permissions = permissions == null ? Set.of() : new LinkedHashSet<>(permissions);
            return this;
        }

        public Builder groups(List<String> groups) {
            this.groups = groups == null ? List.of() : List.copyOf(groups);
            return this;
        }

        public Builder locale(String locale) {
            this.locale = locale;
            return this;
        }

        public Builder issuer(String issuer) {
            this.issuer = issuer;
            return this;
        }

        public Builder audience(List<String> audience) {
            this.audience = audience == null ? null : List.copyOf(audience);
            return this;
        }

        public PrincipalClaims build() {
            return new PrincipalClaims(userId, username, name, email, tenantId, tenantKey, root, permissions, groups,
                    locale, issuer, audience);
        }
    }
}
