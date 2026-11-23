package net.bombonato.olympus.registry.backup;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import net.bombonato.olympus.registry.backup.BackupCapabilityClient.BackupCapability;
import net.bombonato.olympus.registry.domain.ModuleEntity;
import net.bombonato.olympus.registry.domain.ModuleRepository;
import net.bombonato.olympus.registry.service.HealthChecker;

/**
 * Module facts core-service needs to orchestrate a platform backup / restore (internal key only):
 * where each module lives, whether it implements the backup contract, and a synchronous health re-check.
 */
@RestController
@RequestMapping("/internal/modules")
public class InternalModulesController {

    public record InternalModule(String key, String name, String version, String baseUrl, boolean enabled,
            String healthStatus, String lastHealthError, BackupCapability backup) {
    }

    private final ModuleRepository repository;
    private final BackupCapabilityClient capabilities;
    private final HealthChecker healthChecker;
    private final TransactionTemplate tx;

    public InternalModulesController(ModuleRepository repository, BackupCapabilityClient capabilities,
            HealthChecker healthChecker, TransactionTemplate tx) {
        this.repository = repository;
        this.capabilities = capabilities;
        this.healthChecker = healthChecker;
        this.tx = tx;
    }

    @GetMapping
    public List<InternalModule> list(@RequestParam(defaultValue = "true") boolean withBackup) {
        List<ModuleEntity> modules = load();
        if (!withBackup) {
            return modules.stream().map(m -> view(m, null)).toList();
        }
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<BackupCapability>> probes = modules.stream()
                    .map(m -> pool.submit(() -> capabilities.fetch(m.getBaseUrl())))
                    .toList();
            return IntStream.range(0, modules.size())
                    .mapToObj(i -> view(modules.get(i), await(probes.get(i))))
                    .toList();
        }
    }

    @PostMapping("/health-check")
    public List<InternalModule> healthCheck() {
        healthChecker.checkAll();
        return load().stream().map(m -> view(m, null)).toList();
    }

    private List<ModuleEntity> load() {
        return tx.execute(status -> repository.findAll().stream()
                .sorted((a, b) -> a.getKey().compareTo(b.getKey()))
                .toList());
    }

    private static InternalModule view(ModuleEntity m, BackupCapability backup) {
        return new InternalModule(m.getKey(), m.getName(), m.getVersion(), m.getBaseUrl(), m.isEnabled(),
                m.getHealthStatus().name(), m.getLastHealthError(), backup);
    }

    private static BackupCapability await(Future<BackupCapability> future) {
        try {
            return future.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return BackupCapability.unsupported("Interrupted");
        } catch (ExecutionException ex) {
            return BackupCapability.unsupported("Manifest check failed");
        }
    }
}
