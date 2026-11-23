package net.bombonato.olympus.auth.backup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.common.backup.BackupHooks;
import net.bombonato.olympus.common.backup.BackupTables;

/**
 * Tables of olympus_auth included in the platform backup (parents first). Deliberately excluded:
 * {@code refresh_token} and {@code password_reset_token} (sessions — a restore logs everyone out),
 * {@code signing_key} (instance key material) and {@code flyway_schema_history}.
 */
@Configuration(proxyBeanMethods = false)
public class AuthBackupConfig {

    public static final String SERVICE = "auth";

    @Bean
    public BackupTables backupTables() {
        return BackupTables.of(SERVICE, "tenant", "permission_group", "app_user", "user_group", "group_permission",
                "user_permission");
    }

    @Bean
    public BackupHooks authBackupHooks(AuthProperties props) {
        return new EncryptionKeyFingerprintHooks(props.getEncryptionKey());
    }
}
