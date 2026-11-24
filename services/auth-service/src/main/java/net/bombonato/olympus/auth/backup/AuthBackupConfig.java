package net.bombonato.olympus.auth.backup;

import javax.sql.DataSource;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.common.backup.BackupHooks;
import net.bombonato.olympus.common.backup.BackupTables;

/**
 * Tables of olympus_auth included in the platform backup (parents first). Deliberately excluded:
 * {@code refresh_token} and {@code password_reset_token} (sessions — a restore logs everyone out),
 * {@code signing_key} (instance key material) and {@code flyway_schema_history}.
 * {@code tenant.parent_tenant_id} is a deferred foreign key, so children may be restored before their master.
 * Backups taken before schema V4 have no {@code user_tenant}: {@link UserTenantBackfillHooks} re-adds every user's
 * home tenant after the restore.
 */
@Configuration(proxyBeanMethods = false)
public class AuthBackupConfig {

    public static final String SERVICE = "auth";

    @Bean
    public BackupTables backupTables() {
        return BackupTables.of(SERVICE, "tenant", "permission_group", "app_user", "user_group", "group_permission",
                "user_permission", "user_tenant");
    }

    @Bean
    public BackupHooks authBackupHooks(AuthProperties props, DataSource dataSource) {
        return new UserTenantBackfillHooks(new EncryptionKeyFingerprintHooks(props.getEncryptionKey()),
                new JdbcTemplate(dataSource));
    }
}
