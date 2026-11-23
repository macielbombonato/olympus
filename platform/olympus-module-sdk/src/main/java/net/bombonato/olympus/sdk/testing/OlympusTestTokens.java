package net.bombonato.olympus.sdk.testing;

import java.util.List;
import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;

import net.bombonato.olympus.sdk.backup.BackupServiceToken;
import net.bombonato.olympus.sdk.security.OlympusClaims;

/**
 * Ready-to-use MockMvc JWT request post-processors for Olympus module integration tests. Requires
 * {@code spring-security-test} on the module's test classpath.
 */
public final class OlympusTestTokens {

    public static final UUID TENANT_A = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000a");
    public static final UUID TENANT_B = UUID.fromString("bbbbbbbb-0000-0000-0000-00000000000b");
    public static final UUID USER_ADA = UUID.fromString("00000000-0000-0000-0000-0000000000ad");
    public static final UUID USER_BOB = UUID.fromString("00000000-0000-0000-0000-0000000000b0");
    public static final UUID SERVICE_SUBJECT = UUID.fromString("00000000-0000-0000-0000-00000000005e");

    private OlympusTestTokens() {
    }

    public static JwtRequestPostProcessor token(UUID tenantId, boolean root, String... permissions) {
        return token(PrincipalClaims.builder()
                .tenantId(tenantId)
                .tenantKey(TENANT_B.equals(tenantId) ? "tenant-b" : "tenant-a")
                .root(root)
                .permissions(permissions)
                .build());
    }

    public static JwtRequestPostProcessor token(PrincipalClaims claims) {
        Jwt jwt = claims.toJwt();
        return SecurityMockMvcRequestPostProcessors.jwt().jwt(jwt).authorities(List.of());
    }

    public static JwtRequestPostProcessor tokenWithoutTenant(boolean root, String... permissions) {
        return token(PrincipalClaims.builder()
                .tenantId(null)
                .tenantKey(null)
                .root(root)
                .permissions(permissions)
                .build());
    }

    public static Jwt jwt(PrincipalClaims claims) {
        return claims.toJwt();
    }

    /**
     * Same shape as the backup service token auth-service mints for {@code module:<moduleKey>}: no permission, no
     * root, the default tenant, {@code svc = olympus-backup} and {@code scope} ({@code backup:export|import}).
     */
    public static Jwt serviceJwt(String moduleKey, String scope) {
        Jwt base = PrincipalClaims.builder()
                .userId(SERVICE_SUBJECT)
                .username(BackupServiceToken.SERVICE)
                .name(BackupServiceToken.SERVICE)
                .email(BackupServiceToken.SERVICE + "@olympus.local")
                .audience(List.of(OlympusClaims.AUDIENCE, BackupServiceToken.audience(moduleKey)))
                .build()
                .toJwt();
        return Jwt.withTokenValue("test-service-token-" + moduleKey)
                .headers(h -> h.putAll(base.getHeaders()))
                .claims(c -> {
                    c.putAll(base.getClaims());
                    c.put(OlympusClaims.SERVICE, BackupServiceToken.SERVICE);
                    c.put(OlympusClaims.SCOPE, scope);
                })
                .build();
    }

    public static JwtRequestPostProcessor serviceToken(String moduleKey, String scope) {
        return SecurityMockMvcRequestPostProcessors.jwt().jwt(serviceJwt(moduleKey, scope)).authorities(List.of());
    }
}
