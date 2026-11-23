package net.bombonato.olympus.core.backup;

import java.util.Optional;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.actuate.health.Status;

/**
 * {@code backupStorage} component of {@code /actuator/health}: {@code DEGRADED} (HTTP 200) while backup/restore is
 * disabled because the backup directory is not writable. It is not in the liveness/readiness groups, so it never
 * restarts core-service nor takes it out of rotation.
 */
public class BackupStorageHealthIndicator implements HealthIndicator {

    public static final Status DEGRADED = new Status("DEGRADED", "Backup/restore disabled: backup directory unusable");

    private final BackupStorage storage;

    public BackupStorageHealthIndicator(BackupStorage storage) {
        this.storage = storage;
    }

    @Override
    public Health health() {
        Optional<String> problem = storage.problem();
        Health.Builder health = problem.isEmpty() ? Health.up() : Health.status(DEGRADED).withDetail("reason",
                problem.get());
        return health.withDetail("dir", storage.root().toString()).build();
    }
}
