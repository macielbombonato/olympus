package net.bombonato.olympus.auth.sso;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.auth.backup.AuthBackupConfig;
import net.bombonato.olympus.auth.backup.EncryptionKeyFingerprintHooks;

/** V5 schema and its place in the backup (old backups without these tables still restore: they stay empty). */
class SsoMigrationTest {

    private static String sql(String name) throws IOException {
        try (InputStream in = SsoMigrationTest.class.getClassLoader().getResourceAsStream("db/migration/" + name)) {
            assertThat(in).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        }
    }

    @Test
    void v5CreatesProvidersAndSubjectLinksWithTheScopeConstraint() throws IOException {
        String v5 = sql("V5__sso.sql");

        assertThat(v5).contains("create table sso_provider", "key varchar(64) not null unique",
                "client_secret_enc text", "tenant_id uuid references tenant (id) on delete cascade",
                "check ((global and tenant_id is null) or (not global and tenant_id is not null))",
                "check (type in ('oidc'))");
        assertThat(v5).contains("create table sso_identity",
                "provider_id uuid not null references sso_provider (id) on delete cascade",
                "user_id uuid not null references app_user (id) on delete cascade",
                "unique (provider_id, external_subject)");
    }

    @Test
    void ssoTablesAreBackedUpAfterTheirParents() {
        List<String> tables = new AuthBackupConfig().backupTables().tables();

        assertThat(tables.indexOf("sso_provider")).isGreaterThan(tables.indexOf("tenant"));
        assertThat(tables.indexOf("sso_identity")).isGreaterThan(tables.indexOf("sso_provider"))
                .isGreaterThan(tables.indexOf("app_user"));
    }

    @Test
    void restoreWithAnotherEncryptionKeyWarnsAboutSsoSecrets() {
        List<String> warnings = new EncryptionKeyFingerprintHooks("key-a")
                .validateMetadata(Map.of(EncryptionKeyFingerprintHooks.META_KEY, "other-fingerprint"));

        assertThat(warnings).singleElement().asString().contains("SSO client secrets");
    }
}
