package net.bombonato.olympus.registry.backup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import net.bombonato.olympus.common.backup.BackupHooks;
import net.bombonato.olympus.common.backup.BackupTables;
import net.bombonato.olympus.registry.service.HealthChecker;

/** Registered modules (and their permissions) are part of the platform backup. */
@Configuration(proxyBeanMethods = false)
public class RegistryBackupConfig {

    public static final String SERVICE = "registry";

    @Bean
    public BackupTables backupTables() {
        return BackupTables.of(SERVICE, "module", "module_permission", "module_deployment");
    }

    /** Restored health columns are stale; re-probe every module right away (in the background). */
    @Bean
    public BackupHooks registryBackupHooks(HealthChecker healthChecker) {
        return new BackupHooks() {
            @Override
            public void afterRestore() {
                Thread.ofVirtual().name("registry-health-after-restore").start(healthChecker::checkAll);
            }
        };
    }
}
