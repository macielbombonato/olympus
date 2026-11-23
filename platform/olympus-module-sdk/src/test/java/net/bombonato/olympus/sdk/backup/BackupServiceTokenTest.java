package net.bombonato.olympus.sdk.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.security.OlympusClaims;
import net.bombonato.olympus.sdk.security.OlympusPrincipal;
import net.bombonato.olympus.sdk.testing.OlympusTestTokens;
import net.bombonato.olympus.sdk.testing.PrincipalClaims;

class BackupServiceTokenTest {

    private static final ModuleManifest MANIFEST = ModuleManifest.builder("billing", "Billing", "1")
            .permission("BILLING_READ", "Read").backup().build();

    @Test
    void acceptsTheBackupTokenOfThisModuleAndScope() {
        Jwt export = OlympusTestTokens.serviceJwt("billing", BackupServiceToken.SCOPE_EXPORT);

        assertThatCode(() -> BackupServiceToken.require(export, MANIFEST, BackupServiceToken.SCOPE_EXPORT))
                .doesNotThrowAnyException();
        assertThat(BackupServiceToken.isServiceToken(export)).isTrue();
        assertThat(export.getAudience()).containsExactly(OlympusClaims.AUDIENCE, "module:billing");

        OlympusPrincipal principal = OlympusPrincipal.fromJwt(export);
        assertThat(principal.root()).isFalse();
        assertThat(principal.permissions()).isEmpty();
        assertThat(principal.tenantId()).isEqualTo(OlympusTestTokens.TENANT_A);
        assertThat(OlympusTestTokens.serviceToken("billing", BackupServiceToken.SCOPE_IMPORT)
                .postProcessRequest(new MockHttpServletRequest())).isNotNull();
    }

    @Test
    void rejectsWrongScopeAudienceOrUserTokens() {
        Jwt export = OlympusTestTokens.serviceJwt("billing", BackupServiceToken.SCOPE_EXPORT);
        Jwt otherModule = OlympusTestTokens.serviceJwt("crm", BackupServiceToken.SCOPE_EXPORT);
        Jwt user = PrincipalClaims.root(OlympusTestTokens.TENANT_A).toJwt();

        assertThatThrownBy(() -> BackupServiceToken.require(export, MANIFEST, BackupServiceToken.SCOPE_IMPORT))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> BackupServiceToken.require(otherModule, MANIFEST, BackupServiceToken.SCOPE_EXPORT))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> BackupServiceToken.require(user, MANIFEST, BackupServiceToken.SCOPE_EXPORT))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> BackupServiceToken.require(null, MANIFEST, BackupServiceToken.SCOPE_EXPORT))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(BackupServiceToken.matches(export, "billing", null)).isFalse();
        assertThat(BackupServiceToken.isServiceToken(user)).isFalse();
        assertThat(BackupServiceToken.isServiceToken(null)).isFalse();
    }

    @Test
    void rejectsAServiceTokenWithoutAudienceOrFromAnotherService() {
        Instant now = Instant.now();
        Jwt noAudience = Jwt.withTokenValue("t").header("alg", "RS256").subject("s").issuedAt(now)
                .expiresAt(now.plusSeconds(60)).claim(OlympusClaims.SERVICE, BackupServiceToken.SERVICE)
                .claim(OlympusClaims.SCOPE, BackupServiceToken.SCOPE_EXPORT).build();
        Jwt otherService = Jwt.withTokenValue("t").header("alg", "RS256").subject("s").issuedAt(now)
                .expiresAt(now.plusSeconds(60)).audience(List.of("module:billing"))
                .claim(OlympusClaims.SERVICE, "olympus-other").claim(OlympusClaims.SCOPE, BackupServiceToken.SCOPE_EXPORT)
                .build();

        assertThat(BackupServiceToken.matches(noAudience, "billing", BackupServiceToken.SCOPE_EXPORT)).isFalse();
        assertThat(BackupServiceToken.matches(otherService, "billing", BackupServiceToken.SCOPE_EXPORT)).isFalse();
    }
}
