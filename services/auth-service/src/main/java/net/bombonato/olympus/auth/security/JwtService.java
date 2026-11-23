package net.bombonato.olympus.auth.security;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import net.bombonato.olympus.common.security.OlympusClaims;

/** Issues RS256 access tokens and the public JWKS document. */
public class JwtService {

    public record AccessClaims(
            UUID userId,
            String username,
            String name,
            String email,
            String tenantKey,
            UUID tenantId,
            boolean root,
            List<String> permissions,
            List<String> groups,
            String locale,
            String issuer,
            Instant issuedAt,
            java.time.Duration ttl) {
    }

    public record JwkMaterial(RSAPublicKey publicKey, String kid) {
    }

    public String issue(AccessClaims claims, RSAPrivateKey privateKey, String kid) {
        try {
            Instant issuedAt = claims.issuedAt().truncatedTo(ChronoUnit.SECONDS);
            Instant expiresAt = issuedAt.plus(claims.ttl());
            List<String> permissions = normalize(claims.permissions());
            List<String> groups = normalize(claims.groups());
            JWTClaimsSet set = new JWTClaimsSet.Builder()
                    .issuer(claims.issuer())
                    .subject(claims.userId().toString())
                    .jwtID(UUID.randomUUID().toString())
                    .issueTime(Date.from(issuedAt))
                    .expirationTime(Date.from(expiresAt))
                    .claim("aud", List.of(OlympusClaims.AUDIENCE))
                    .claim(OlympusClaims.USERNAME, claims.username())
                    .claim(OlympusClaims.NAME, claims.name())
                    .claim(OlympusClaims.EMAIL, claims.email())
                    .claim(OlympusClaims.TENANT, claims.tenantKey())
                    .claim(OlympusClaims.TENANT_ID, claims.tenantId().toString())
                    .claim(OlympusClaims.ROOT, claims.root())
                    .claim(OlympusClaims.PERMISSIONS, permissions)
                    .claim(OlympusClaims.GROUPS, groups)
                    .claim(OlympusClaims.LOCALE, claims.locale() == null ? "en" : claims.locale())
                    .build();
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(kid)
                    .type(JOSEObjectType.JWT)
                    .build();
            SignedJWT jwt = new SignedJWT(header, set);
            jwt.sign(new RSASSASigner(privateKey));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Could not sign access token", ex);
        }
    }

    /**
     * Short-lived token for platform → module calls (backup). It carries no permission and no root flag, the module
     * audience and the {@code svc}/{@code scope} claims; platform services reject any token with {@code svc}.
     */
    public record ServiceClaims(
            UUID subject,
            String service,
            String scope,
            String audience,
            String tenantKey,
            UUID tenantId,
            String issuer,
            Instant issuedAt,
            java.time.Duration ttl) {
    }

    public String issueService(ServiceClaims claims, RSAPrivateKey privateKey, String kid) {
        try {
            Instant issuedAt = claims.issuedAt().truncatedTo(ChronoUnit.SECONDS);
            JWTClaimsSet set = new JWTClaimsSet.Builder()
                    .issuer(claims.issuer())
                    .subject(claims.subject().toString())
                    .jwtID(UUID.randomUUID().toString())
                    .issueTime(Date.from(issuedAt))
                    .expirationTime(Date.from(issuedAt.plus(claims.ttl())))
                    .claim("aud", List.of(OlympusClaims.AUDIENCE, claims.audience()))
                    .claim(OlympusClaims.USERNAME, claims.service())
                    .claim(OlympusClaims.NAME, claims.service())
                    .claim(OlympusClaims.TENANT, claims.tenantKey())
                    .claim(OlympusClaims.TENANT_ID, claims.tenantId().toString())
                    .claim(OlympusClaims.ROOT, false)
                    .claim(OlympusClaims.PERMISSIONS, List.of())
                    .claim(OlympusClaims.GROUPS, List.of())
                    .claim(OlympusClaims.LOCALE, "en")
                    .claim(OlympusClaims.SERVICE, claims.service())
                    .claim(OlympusClaims.SCOPE, claims.scope())
                    .build();
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).type(JOSEObjectType.JWT).build();
            SignedJWT jwt = new SignedJWT(header, set);
            jwt.sign(new RSASSASigner(privateKey));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Could not sign service token", ex);
        }
    }

    /** Public keys only. */
    public Map<String, Object> jwks(List<JwkMaterial> keys) {
        List<JWK> jwks = new ArrayList<>();
        for (JwkMaterial material : keys) {
            jwks.add(new RSAKey.Builder(material.publicKey())
                    .keyID(material.kid())
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .build());
        }
        return new LinkedHashMap<>(new JWKSet(jwks).toPublicJWKSet().toJSONObject());
    }

    private static List<String> normalize(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        return values.stream().filter(v -> v != null && !v.isBlank()).distinct().sorted().toList();
    }
}
