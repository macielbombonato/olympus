package net.bombonato.olympus.auth.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import net.bombonato.olympus.auth.AuthTestData;
import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.repo.TenantRepository;
import net.bombonato.olympus.auth.security.ActiveKey;
import net.bombonato.olympus.auth.security.JwtService;
import net.bombonato.olympus.auth.security.PemKeys;
import net.bombonato.olympus.auth.security.SigningKeyProvider;
import net.bombonato.olympus.common.backup.BackupHooks;
import net.bombonato.olympus.common.backup.BackupTables;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.OlympusClaims;
import net.bombonato.olympus.common.web.ApiException;

class AuthBackupTest {

    private static ActiveKey key;
    private final SigningKeyProvider keys = mock(SigningKeyProvider.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final AuthProperties props = new AuthProperties();
    private final OlympusProperties olympus = new OlympusProperties();
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private final Tenant tenant = AuthTestData.tenant("default", RecordStatus.ACTIVE);

    @BeforeAll
    static void generate() {
        key = PemKeys.generate(2048);
    }

    private ServiceTokenController controller() {
        when(keys.current()).thenReturn(key);
        olympus.setIssuer("olympus");
        return new ServiceTokenController(keys, new JwtService(), tenants, props, olympus,
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private static Jwt decode(String token) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key.publicKey()).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("olympus"));
        return decoder.decode(token);
    }

    @Test
    void mintsAShortLivedModuleScopedTokenWithoutPrivileges() {
        when(tenants.findByKey("default")).thenReturn(Optional.of(tenant));

        ServiceTokenController.ServiceTokenResponse response = controller()
                .issue(new ServiceTokenController.ServiceTokenRequest("module:vibe-manager", "backup:export"));

        Jwt jwt = decode(response.token());
        assertThat(response.expiresAt()).isEqualTo(now.plus(ServiceTokenController.TTL));
        assertThat(jwt.getAudience()).containsExactly("olympus", "module:vibe-manager");
        assertThat(jwt.getClaimAsString(OlympusClaims.SERVICE)).isEqualTo(ServiceTokenController.SERVICE);
        assertThat(jwt.getClaimAsString(OlympusClaims.SCOPE)).isEqualTo("backup:export");
        assertThat(jwt.getClaimAsBoolean(OlympusClaims.ROOT)).isFalse();
        assertThat(jwt.getClaimAsStringList(OlympusClaims.PERMISSIONS)).isEmpty();
        assertThat(jwt.getClaimAsString(OlympusClaims.TENANT_ID)).isEqualTo(tenant.getId().toString());
        assertThat(jwt.getHeaders()).containsEntry("kid", key.kid());
        assertThat(jwt.getExpiresAt()).isEqualTo(now.plus(Duration.ofMinutes(15)));
        assertThat(OlympusSecurityAutoConfiguration.tokenValidator("olympus").validate(jwt).hasErrors())
                .as("platform services must refuse service tokens").isTrue();
    }

    @Test
    void fallsBackToAnyTenantAndFailsWhenThereIsNone() {
        props.setDefaultTenant(null);
        when(tenants.findByKey("default")).thenReturn(Optional.empty());
        when(tenants.findAll()).thenReturn(List.of(tenant)).thenReturn(List.of());
        ServiceTokenController controller = controller();
        ServiceTokenController.ServiceTokenRequest request =
                new ServiceTokenController.ServiceTokenRequest("module:crm", "backup:import");

        assertThat(controller.issue(request).token()).isNotBlank();
        assertThatThrownBy(() -> controller.issue(request)).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void productionConstructorUsesTheSystemClock() {
        when(keys.current()).thenReturn(key);
        when(tenants.findByKey("default")).thenReturn(Optional.of(tenant));
        olympus.setIssuer("olympus");
        ServiceTokenController controller = new ServiceTokenController(keys, new JwtService(), tenants, props, olympus);

        assertThat(controller.issue(new ServiceTokenController.ServiceTokenRequest("module:crm", "backup:export"))
                .expiresAt()).isAfter(Instant.now());
    }

    @Test
    void rejectsUnknownAudiencesAndScopes() {
        ServiceTokenController controller = controller();
        for (ServiceTokenController.ServiceTokenRequest bad : List.of(
                new ServiceTokenController.ServiceTokenRequest("olympus", "backup:export"),
                new ServiceTokenController.ServiceTokenRequest(null, "backup:export"),
                new ServiceTokenController.ServiceTokenRequest("module:../x", "backup:export"),
                new ServiceTokenController.ServiceTokenRequest("module:crm", "admin"),
                new ServiceTokenController.ServiceTokenRequest("module:crm", null))) {
            assertThatThrownBy(() -> controller.issue(bad)).isInstanceOfSatisfying(ApiException.class,
                    ex -> assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThatThrownBy(() -> controller.issue(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void encryptionKeyFingerprintWarnsOnlyOnMismatch() {
        EncryptionKeyFingerprintHooks hooks = new EncryptionKeyFingerprintHooks("key-a");
        Map<String, String> meta = hooks.exportMetadata();

        assertThat(meta.get(EncryptionKeyFingerprintHooks.META_KEY)).hasSize(16).doesNotContain("key-a");
        assertThat(hooks.validateMetadata(meta)).isEmpty();
        assertThat(hooks.validateMetadata(Map.of())).isEmpty();
        assertThat(hooks.validateMetadata(null)).isEmpty();
        assertThat(new EncryptionKeyFingerprintHooks("key-b").validateMetadata(meta))
                .singleElement().asString().contains("OLYMPUS_ENCRYPTION_KEY");
        assertThat(EncryptionKeyFingerprintHooks.fingerprint(null)).isEqualTo(EncryptionKeyFingerprintHooks.fingerprint(" "));
    }

    @Test
    void backupConfigListsSessionFreeTables() {
        AuthBackupConfig config = new AuthBackupConfig();
        BackupTables tables = config.backupTables();
        props.setEncryptionKey("k");

        assertThat(tables.service()).isEqualTo("auth");
        assertThat(tables.tables()).startsWith("tenant").doesNotContain("refresh_token", "password_reset_token",
                "signing_key", "flyway_schema_history");
        assertThat(tables.tables()).endsWith("user_tenant", "sso_provider", "sso_identity");
        assertThat(tables.tables().indexOf("user_tenant")).isGreaterThan(tables.tables().indexOf("app_user"));
        assertThat(config.authBackupHooks(props, mock(DataSource.class)).exportMetadata())
                .containsKey(EncryptionKeyFingerprintHooks.META_KEY);
    }

    @Test
    void restoreBackfillsTheHomeTenantOfEveryUserAndDelegatesMetadata() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BackupHooks delegate = mock(BackupHooks.class);
        when(delegate.exportMetadata()).thenReturn(Map.of("k", "v"));
        when(delegate.validateMetadata(Map.of("k", "w"))).thenReturn(List.of("warn"));
        UserTenantBackfillHooks hooks = new UserTenantBackfillHooks(delegate, jdbc);

        assertThat(hooks.exportMetadata()).containsEntry("k", "v");
        assertThat(hooks.validateMetadata(Map.of("k", "w"))).containsExactly("warn");
        hooks.afterRestore();

        verify(delegate).afterRestore();
        verify(jdbc).update(UserTenantBackfillHooks.BACKFILL);
        assertThat(UserTenantBackfillHooks.BACKFILL).contains("ON CONFLICT DO NOTHING").contains("FROM app_user");
    }
}
