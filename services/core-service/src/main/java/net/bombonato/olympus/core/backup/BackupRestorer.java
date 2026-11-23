package net.bombonato.olympus.core.backup;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.backup.SchemaVersions;
import net.bombonato.olympus.common.backup.ServiceBackupInfo;
import net.bombonato.olympus.common.backup.ServiceImportReport;
import net.bombonato.olympus.core.backup.BackupApi.Component;
import net.bombonato.olympus.core.backup.BackupApi.ComponentKind;
import net.bombonato.olympus.core.backup.BackupApi.ComponentStatus;
import net.bombonato.olympus.core.backup.BackupApi.StepKey;
import net.bombonato.olympus.core.backup.BackupApi.StepStatus;
import net.bombonato.olympus.core.backup.BackupArchiveExtractor.Extracted;
import net.bombonato.olympus.core.backup.PlatformClient.RegistryModule;

/**
 * Validates and restores a backup archive. Nothing is replaced until the archive was decrypted, every checksum
 * matched the manifest and every platform dump was loaded successfully in a rolled-back transaction (dry run).
 * The restore then replaces auth, registry and core (one transaction each), the uploaded files and the module
 * data, refreshes the gateway routes and re-checks module health. Running it again gives the same result.
 */
public class BackupRestorer {

    private static final Logger log = LoggerFactory.getLogger(BackupRestorer.class);
    static final String IMPORT_SCOPE = "backup:import";
    static final String FILES_PREFIX = "files/";

    /** Options of one validation / restore. */
    public record Options(char[] password, boolean dryRun) {
    }

    private final List<ServiceEndpoint> services;
    private final PlatformClient client;
    private final BackupStorage storage;
    private final BackupProperties props;
    private final Path filesDir;
    private final ObjectMapper mapper;

    public BackupRestorer(List<ServiceEndpoint> services, PlatformClient client, BackupStorage storage,
            BackupProperties props, Path filesDir, ObjectMapper mapper) {
        this.services = services;
        this.client = client;
        this.storage = storage;
        this.props = props;
        this.filesDir = filesDir;
        this.mapper = mapper;
    }

    public BackupApi.Report run(BackupJob job, Path archive, Options options) {
        Path work = null;
        try {
            work = storage.newWorkDir();
            return new Run(job, options).execute(archive, work);
        } catch (IOException ex) {
            throw new BackupException(BackupErrorCode.INTERNAL, "Could not read the backup file ("
                    + ex.getClass().getSimpleName() + ")");
        } catch (UncheckedIOException ex) {
            throw new BackupException(BackupErrorCode.INTERNAL, "Could not read the backup file");
        } finally {
            BackupStorage.deleteTree(work);
        }
    }

    private final class Run {

        private final BackupJob job;
        private final Options options;
        private final List<Component> components = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private final List<BackupApi.ModuleSkip> withoutBackup = new ArrayList<>();
        private Map<String, Extracted> entries;
        private BackupManifest manifest;
        private boolean encrypted;

        Run(BackupJob job, Options options) {
            this.job = job;
            this.options = options;
        }

        BackupApi.Report execute(Path archive, Path work) throws IOException {
            extract(archive, work);
            verify();
            validate();
            if (options.dryRun()) {
                return report(false);
            }
            components.clear();
            for (ServiceEndpoint service : services) {
                restoreService(service);
            }
            restoreFiles();
            restoreModules();
            refresh();
            health();
            return report(true);
        }

        private BackupApi.Report report(boolean sessionInvalidated) {
            return new BackupApi.Report(manifest.formatVersion(), manifest.createdAt(), manifest.platformVersion(),
                    encrypted, List.copyOf(components), List.copyOf(warnings), List.copyOf(withoutBackup),
                    sessionInvalidated);
        }

        private void extract(Path archive, Path work) throws IOException {
            job.begin(StepKey.EXTRACT);
            try (InputStream raw = new BufferedInputStream(Files.newInputStream(archive), 256 * 1024)) {
                raw.mark(BackupCrypto.MAGIC.length);
                byte[] head = raw.readNBytes(BackupCrypto.MAGIC.length);
                raw.reset();
                encrypted = BackupCrypto.isEncrypted(head);
                InputStream in = encrypted ? BackupCrypto.decrypt(raw, options.password()) : raw;
                entries = new BackupArchiveExtractor(props.getMaxExtractedSize().toBytes(), props.getMaxEntries())
                        .extract(in, work.resolve("content"));
            }
            job.done(StepKey.EXTRACT, entries.size() + " entries");
        }

        private void verify() {
            job.begin(StepKey.VERIFY);
            Extracted manifestEntry = entries.get(BackupManifest.ENTRY_NAME);
            if (manifestEntry == null) {
                throw new BackupException(BackupErrorCode.CORRUPTED, "manifest.json is missing: not an Olympus backup");
            }
            try {
                manifest = mapper.readValue(manifestEntry.path().toFile(), BackupManifest.class);
            } catch (IOException ex) {
                throw new BackupException(BackupErrorCode.CORRUPTED, "manifest.json is unreadable");
            }
            if (!BackupManifest.FORMAT.equals(manifest.format())) {
                throw new BackupException(BackupErrorCode.UNSUPPORTED_FORMAT, "Not an Olympus backup");
            }
            if (manifest.formatVersion() < 1 || manifest.formatVersion() > BackupManifest.FORMAT_VERSION) {
                throw new BackupException(BackupErrorCode.UNSUPPORTED_FORMAT, "Backup format version "
                        + manifest.formatVersion() + " is not supported by this platform version");
            }
            Set<String> listed = new HashSet<>();
            for (BackupManifest.Entry expected : nonNull(manifest.entries())) {
                Extracted actual = entries.get(expected.name());
                if (actual == null) {
                    throw new BackupException(BackupErrorCode.CORRUPTED, "Backup entry is missing: " + expected.name());
                }
                if (actual.size() != expected.size() || !actual.sha256().equalsIgnoreCase(expected.sha256())) {
                    throw new BackupException(BackupErrorCode.CHECKSUM_MISMATCH,
                            "Checksum mismatch for " + expected.name() + ": the file is corrupted or was modified");
                }
                listed.add(expected.name());
            }
            for (String name : entries.keySet()) {
                if (!name.equals(BackupManifest.ENTRY_NAME) && !listed.contains(name)) {
                    throw new BackupException(BackupErrorCode.CHECKSUM_MISMATCH,
                            "Entry not listed in the manifest: " + name);
                }
            }
            for (ServiceEndpoint service : services) {
                serviceEntry(service.name());
            }
            for (BackupManifest.ModuleEntry module : nonNull(manifest.modules())) {
                if (!("modules/" + module.key() + ".bin").equals(module.entry()) || !listed.contains(module.entry())) {
                    throw new BackupException(BackupErrorCode.CORRUPTED, "Module entry is missing: " + module.key());
                }
            }
            job.done(StepKey.VERIFY, listed.size() + " checksums verified");
        }

        private BackupManifest.ServiceEntry serviceEntry(String name) {
            return nonNull(manifest.services()).stream()
                    .filter(s -> name.equals(s.name()) && ("services/" + name + ".ndjson").equals(s.entry())
                            && entries.containsKey(s.entry()))
                    .findFirst()
                    .orElseThrow(() -> new BackupException(BackupErrorCode.CORRUPTED,
                            "The backup has no data for service " + name));
        }

        private void validate() throws IOException {
            job.begin(StepKey.VALIDATE);
            for (ServiceEndpoint service : services) {
                BackupManifest.ServiceEntry entry = serviceEntry(service.name());
                ServiceBackupInfo target = service.info();
                checkSchema(service.name(), entry.schemaVersion(), target.schemaVersion());
                ServiceImportReport report = service.importDump(entries.get(entry.entry()).path(), true);
                prefixed(service.name(), report.warnings());
                components.add(serviceComponent(report, ComponentStatus.VALID));
            }
            components.add(filesComponent(ComponentStatus.VALID));
            if (options.dryRun()) {
                validateModules();
            } else {
                for (BackupManifest.ModuleEntry module : nonNull(manifest.modules())) {
                    components.add(moduleComponent(module, ComponentStatus.SKIPPED,
                            "validated after the registry is restored"));
                }
            }
            job.complete(StepKey.VALIDATE, warnings.isEmpty() ? StepStatus.DONE : StepStatus.WARNING,
                    warnings.size() + " warnings");
        }

        private void checkSchema(String service, String backup, String target) {
            if (backup == null || backup.isBlank()) {
                throw new BackupException(BackupErrorCode.CORRUPTED, "The backup has no schema version for " + service);
            }
            int cmp;
            try {
                cmp = SchemaVersions.compare(backup, target);
            } catch (IllegalArgumentException ex) {
                throw new BackupException(BackupErrorCode.CORRUPTED, "Invalid schema version for " + service);
            }
            if (cmp > 0) {
                throw new BackupException(BackupErrorCode.SCHEMA_TOO_NEW, "The " + service + " data comes from a newer "
                        + "platform (schema " + backup + " > " + target + "). Upgrade this installation first.");
            }
        }

        private void validateModules() {
            List<RegistryModule> current = currentModules();
            for (BackupManifest.ModuleEntry module : nonNull(manifest.modules())) {
                Optional<RegistryModule> registered = current.stream()
                        .filter(m -> m.key().equals(module.key())).findFirst();
                if (registered.isEmpty() || !registered.get().backupSupported()) {
                    components.add(moduleComponent(module, ComponentStatus.SKIPPED,
                            "not reachable yet; restored after the registry, if the module is running"));
                    continue;
                }
                try {
                    String token = client.serviceToken(module.key(), IMPORT_SCOPE);
                    client.importModule(registered.get(), token, entries.get(module.entry()).path(), true);
                    components.add(moduleComponent(module, ComponentStatus.VALID, null));
                } catch (BackupException ex) {
                    warnings.add("Module " + module.key() + " rejected its data: " + ex.getMessage());
                    components.add(moduleComponent(module, ComponentStatus.FAILED, ex.getMessage()));
                }
            }
        }

        private void restoreService(ServiceEndpoint service) throws IOException {
            StepKey step = StepKey.valueOf("RESTORE_" + service.name().toUpperCase(Locale.ROOT));
            job.begin(step);
            BackupManifest.ServiceEntry entry = serviceEntry(service.name());
            ServiceImportReport report;
            try {
                report = service.importDump(entries.get(entry.entry()).path(), false);
            } catch (BackupException ex) {
                List<String> done = components.stream().map(Component::name).toList();
                String restored = done.isEmpty() ? "" : " Already restored: " + String.join(", ", done)
                        + ". Fix the cause and run the restore again (it is safe to repeat).";
                throw new BackupException(ex.code(), ex.getMessage() + "." + restored);
            }
            components.add(serviceComponent(report, ComponentStatus.RESTORED));
            log.info("Backup restore: {} restored ({} rows)", service.name(), report.rows());
            job.done(step, report.rows() + " rows");
        }

        private void restoreFiles() throws IOException {
            job.begin(StepKey.RESTORE_FILES);
            if (!manifest.includesFiles()) {
                warnings.add("The backup does not contain uploaded files; the existing files were kept");
                components.add(filesComponent(ComponentStatus.SKIPPED));
                job.complete(StepKey.RESTORE_FILES, StepStatus.SKIPPED, null);
                return;
            }
            Path root = filesDir.toAbsolutePath().normalize();
            Files.createDirectories(root);
            Set<Path> keep = new HashSet<>();
            for (Extracted entry : entries.values()) {
                if (!entry.name().startsWith(FILES_PREFIX)) {
                    continue;
                }
                Path target = root.resolve(entry.name().substring(FILES_PREFIX.length())).normalize();
                if (!target.startsWith(root) || target.equals(root)) {
                    throw new BackupException(BackupErrorCode.UNSAFE_ENTRY, "Unsafe file entry: " + entry.name());
                }
                Files.createDirectories(target.getParent());
                Path temp = target.resolveSibling(target.getFileName() + ".restore-tmp");
                Files.copy(entry.path(), temp, StandardCopyOption.REPLACE_EXISTING);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                keep.add(target);
            }
            int removed = 0;
            List<Path> existing;
            try (Stream<Path> walk = Files.walk(root)) {
                existing = walk.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path path : existing) {
                if (path.equals(root)) {
                    continue;
                }
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    try (Stream<Path> children = Files.list(path)) {
                        if (children.findAny().isEmpty()) {
                            Files.delete(path);
                        }
                    }
                } else if (!keep.contains(path)) {
                    Files.delete(path);
                    removed++;
                }
            }
            components.add(filesComponent(ComponentStatus.RESTORED));
            job.done(StepKey.RESTORE_FILES, keep.size() + " files restored, " + removed + " removed");
        }

        private void restoreModules() {
            job.begin(StepKey.RESTORE_MODULES);
            List<RegistryModule> current = currentModules();
            Set<String> inBackup = new HashSet<>();
            boolean problems = false;
            for (BackupManifest.ModuleEntry module : nonNull(manifest.modules())) {
                inBackup.add(module.key());
                Optional<RegistryModule> registered = current.stream()
                        .filter(m -> m.key().equals(module.key())).findFirst();
                if (registered.isEmpty() || !registered.get().backupSupported()) {
                    problems = true;
                    warnings.add("Module " + module.key() + " is not reachable or no longer supports backups; its "
                            + "data was not restored. Start the module and run the restore again.");
                    components.add(moduleComponent(module, ComponentStatus.SKIPPED, "module not reachable"));
                    continue;
                }
                try {
                    String token = client.serviceToken(module.key(), IMPORT_SCOPE);
                    client.importModule(registered.get(), token, entries.get(module.entry()).path(), false);
                    components.add(moduleComponent(module, ComponentStatus.RESTORED, null));
                } catch (BackupException ex) {
                    problems = true;
                    log.warn("Module {} restore failed: {} {}", module.key(), ex.code(), ex.getMessage());
                    warnings.add("Module " + module.key() + " could not restore its data: " + ex.getMessage());
                    components.add(moduleComponent(module, ComponentStatus.FAILED, ex.getMessage()));
                }
            }
            for (RegistryModule module : current) {
                if (!inBackup.contains(module.key())) {
                    String reason = module.backupSupported() ? "Not included in this backup"
                            : module.backup() == null || module.backup().reason() == null
                                    ? "The module does not implement the backup contract" : module.backup().reason();
                    withoutBackup.add(new BackupApi.ModuleSkip(module.key(), module.name(), reason));
                }
            }
            if (!withoutBackup.isEmpty()) {
                problems = true;
                warnings.add(withoutBackup.size() + " module(s) have no data in this backup; restore their own "
                        + "databases separately (e.g. pg_dump)");
            }
            job.complete(StepKey.RESTORE_MODULES, problems ? StepStatus.WARNING : StepStatus.DONE, null);
        }

        private void refresh() {
            job.begin(StepKey.REFRESH);
            if (client.refreshGatewayRoutes()) {
                job.done(StepKey.REFRESH, null);
            } else {
                warnings.add("The gateway did not confirm the route refresh; routes update within its polling "
                        + "interval");
                job.complete(StepKey.REFRESH, StepStatus.WARNING, "gateway did not confirm");
            }
        }

        private void health() {
            job.begin(StepKey.HEALTH);
            try {
                List<RegistryModule> modules = client.healthCheck();
                List<String> down = modules.stream().filter(RegistryModule::enabled)
                        .filter(m -> !"UP".equals(m.healthStatus())).map(RegistryModule::key).toList();
                if (down.isEmpty()) {
                    job.done(StepKey.HEALTH, modules.size() + " modules checked");
                } else {
                    warnings.add("Modules not healthy after the restore: " + String.join(", ", down));
                    job.complete(StepKey.HEALTH, StepStatus.WARNING, String.join(", ", down));
                }
            } catch (BackupException ex) {
                warnings.add("Module health re-check failed: " + ex.getMessage());
                job.complete(StepKey.HEALTH, StepStatus.WARNING, ex.getMessage());
            }
        }

        private List<RegistryModule> currentModules() {
            try {
                return client.modules();
            } catch (BackupException ex) {
                warnings.add("Module list unavailable: " + ex.getMessage());
                return List.of();
            }
        }

        private void prefixed(String service, List<String> list) {
            for (String warning : nonNull(list)) {
                warnings.add(service + ": " + warning);
            }
        }

        private Component serviceComponent(ServiceImportReport report, ComponentStatus status) {
            List<BackupApi.TableReport> tables = nonNull(report.tables()).stream()
                    .map(t -> new BackupApi.TableReport(t.name(), t.rows(), t.skippedColumns()))
                    .toList();
            return new Component(report.service(), ComponentKind.SERVICE, status, report.backupSchemaVersion(),
                    report.targetSchemaVersion(), tables, report.rows(), null, null, null);
        }

        private Component filesComponent(ComponentStatus status) {
            if (!manifest.includesFiles()) {
                return new Component("files", ComponentKind.FILES, ComponentStatus.SKIPPED, null, null, null, null,
                        null, null, "not in the backup");
            }
            long count = 0;
            long bytes = 0;
            for (Extracted entry : entries.values()) {
                if (entry.name().startsWith(FILES_PREFIX)) {
                    count++;
                    bytes += entry.size();
                }
            }
            return new Component("files", ComponentKind.FILES, status, null, null, null, null, count, bytes, null);
        }

        private Component moduleComponent(BackupManifest.ModuleEntry module, ComponentStatus status, String detail) {
            Extracted data = entries.get(module.entry());
            return new Component("module:" + module.key(), ComponentKind.MODULE, status, module.version(), null, null,
                    null, null, data == null ? null : data.size(), detail);
        }
    }

    static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }
}
