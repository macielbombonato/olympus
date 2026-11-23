package net.bombonato.olympus.core.backup;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.core.backup.BackupApi.Component;
import net.bombonato.olympus.core.backup.BackupApi.ComponentKind;
import net.bombonato.olympus.core.backup.BackupApi.ComponentStatus;
import net.bombonato.olympus.core.backup.BackupApi.StepKey;
import net.bombonato.olympus.core.backup.BackupApi.StepStatus;
import net.bombonato.olympus.core.backup.PlatformClient.RegistryModule;

/**
 * Builds one backup archive: the three platform dumps (streamed straight into the zip), the uploaded files and the
 * exports of modules implementing the backup contract. A module that fails or does not support the contract is
 * recorded as skipped with a warning; a platform service that fails aborts the backup.
 */
public class BackupExporter {

    private static final Logger log = LoggerFactory.getLogger(BackupExporter.class);
    static final String EXPORT_SCOPE = "backup:export";

    /** Options of one export. */
    public record Options(char[] password, boolean includeFiles, boolean includeModules, String createdBy) {

        boolean encrypted() {
            return password != null && password.length > 0;
        }
    }

    private final List<ServiceEndpoint> services;
    private final PlatformClient client;
    private final BackupStorage storage;
    private final BackupProperties props;
    private final Path filesDir;
    private final ObjectMapper mapper;
    private final Clock clock;

    public BackupExporter(List<ServiceEndpoint> services, PlatformClient client, BackupStorage storage,
            BackupProperties props, Path filesDir, ObjectMapper mapper, Clock clock) {
        this.services = services;
        this.client = client;
        this.storage = storage;
        this.props = props;
        this.filesDir = filesDir;
        this.mapper = mapper;
        this.clock = clock;
    }

    public BackupStorage.Stored run(BackupJob job, Options options) {
        String id = storage.newBackupId();
        Path part = storage.partFile(id);
        Path work = null;
        try {
            work = storage.newWorkDir();
            Run run = new Run(job, options, work);
            try (OutputStream file = new BufferedOutputStream(Files.newOutputStream(part), 256 * 1024);
                    OutputStream sink = options.encrypted()
                            ? BackupCrypto.encrypt(file, options.password(), props.getPbkdf2Iterations())
                            : file;
                    BackupArchiveWriter archive = new BackupArchiveWriter(sink)) {
                run.write(archive);
            }
            BackupStorage.Stored stored = storage.publish(id, options.encrypted(), run.fileMeta(id));
            job.backupId(id);
            job.report(new BackupApi.Report(BackupManifest.FORMAT_VERSION, stored.meta().createdAt(),
                    props.getPlatformVersion(), options.encrypted(), run.components, run.warnings,
                    run.skipped.stream().map(BackupExporter::skip).toList(), false));
            job.done(StepKey.FINALIZE, stored.meta().fileName());
            List<String> pruned = storage.applyRetention(props.getRetentionCount(), props.getRetentionDays());
            if (!pruned.isEmpty()) {
                log.info("Backup retention removed {} old backup(s)", pruned.size());
            }
            return stored;
        } catch (IOException ex) {
            throw new BackupException(BackupErrorCode.INTERNAL, "Could not write the backup file ("
                    + ex.getClass().getSimpleName() + ")");
        } catch (UncheckedIOException ex) {
            throw new BackupException(BackupErrorCode.INTERNAL, "Could not write the backup file");
        } finally {
            deleteQuietly(part);
            BackupStorage.deleteTree(work);
        }
    }

    static BackupApi.ModuleSkip skip(BackupManifest.ModuleSkip skip) {
        return new BackupApi.ModuleSkip(skip.key(), skip.name(), skip.reason());
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn("Could not delete temporary backup file {}", path.getFileName());
        }
    }

    /** State of one export run. */
    private final class Run {

        private final BackupJob job;
        private final Options options;
        private final Path work;
        private final Instant createdAt = clock.instant();
        private final List<Component> components = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private final List<BackupManifest.ServiceEntry> serviceEntries = new ArrayList<>();
        private final List<BackupManifest.ModuleEntry> moduleEntries = new ArrayList<>();
        private final List<BackupManifest.ModuleSkip> skipped = new ArrayList<>();
        private BackupManifest.FilesSummary files = new BackupManifest.FilesSummary(0, 0);
        private List<RegistryModule> modules = List.of();

        Run(BackupJob job, Options options, Path work) {
            this.job = job;
            this.options = options;
            this.work = work;
        }

        void write(BackupArchiveWriter archive) throws IOException {
            prepare();
            for (ServiceEndpoint service : services) {
                dumpService(archive, service);
            }
            writeFiles(archive);
            writeModules(archive);
            job.begin(StepKey.FINALIZE);
            BackupManifest manifest = new BackupManifest(BackupManifest.FORMAT, BackupManifest.FORMAT_VERSION,
                    createdAt, options.createdBy(), props.getPlatformVersion(), options.includeFiles(),
                    options.includeModules(), serviceEntries, moduleEntries, skipped, files, archive.entries(),
                    warnings);
            archive.finish(mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
        }

        private void prepare() {
            job.begin(StepKey.PREPARE);
            for (ServiceEndpoint service : services) {
                service.info();
            }
            if (options.includeModules()) {
                try {
                    modules = client.modules();
                } catch (BackupException ex) {
                    warnings.add("Module list unavailable, no module data was included: " + ex.getMessage());
                }
            }
            job.done(StepKey.PREPARE, options.encrypted() ? "encrypted" : "not encrypted");
        }

        private void dumpService(BackupArchiveWriter archive, ServiceEndpoint service) throws IOException {
            StepKey step = StepKey.valueOf(service.name().toUpperCase(Locale.ROOT));
            job.begin(step);
            String entry = "services/" + service.name() + ".ndjson";
            DumpCapture.Summary[] summary = new DumpCapture.Summary[1];
            archive.add(entry, out -> {
                DumpCapture capture = new DumpCapture(out);
                service.export(capture);
                summary[0] = capture.summary(service.name(), mapper);
            });
            DumpCapture.Summary s = summary[0];
            serviceEntries.add(new BackupManifest.ServiceEntry(service.name(), s.schemaVersion(), s.tables(), s.rows(),
                    entry));
            components.add(new Component(service.name(), ComponentKind.SERVICE, ComponentStatus.INCLUDED,
                    s.schemaVersion(), null, null, s.rows(), null, null, s.tables() + " tables"));
            job.done(step, s.rows() + " rows");
        }

        private void writeFiles(BackupArchiveWriter archive) throws IOException {
            job.begin(StepKey.FILES);
            if (!options.includeFiles()) {
                components.add(new Component("files", ComponentKind.FILES, ComponentStatus.SKIPPED, null, null, null,
                        null, null, null, "excluded by request"));
                job.complete(StepKey.FILES, StepStatus.SKIPPED, null);
                return;
            }
            long count = 0;
            long bytes = 0;
            if (Files.isDirectory(filesDir)) {
                Path root = filesDir.toAbsolutePath().normalize();
                List<Path> regular;
                try (Stream<Path> walk = Files.walk(root)) {
                    regular = walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
                }
                for (Path path : regular) {
                    String name = "files/" + root.relativize(path).toString().replace('\\', '/');
                    try {
                        BackupArchiveExtractor.checkName(name);
                    } catch (BackupException ex) {
                        warnings.add("Skipped a stored file with an unsupported name: " + path.getFileName());
                        continue;
                    }
                    bytes += archive.addFile(name, path).size();
                    count++;
                }
            }
            files = new BackupManifest.FilesSummary(count, bytes);
            components.add(new Component("files", ComponentKind.FILES, ComponentStatus.INCLUDED, null, null, null,
                    null, count, bytes, null));
            job.done(StepKey.FILES, count + " files");
        }

        private void writeModules(BackupArchiveWriter archive) throws IOException {
            job.begin(StepKey.MODULES);
            if (!options.includeModules()) {
                job.complete(StepKey.MODULES, StepStatus.SKIPPED, null);
                return;
            }
            for (RegistryModule module : modules) {
                if (!module.backupSupported()) {
                    String reason = module.backup() == null || module.backup().reason() == null
                            ? "The module does not implement the backup contract" : module.backup().reason();
                    skipped.add(new BackupManifest.ModuleSkip(module.key(), module.name(), reason));
                    continue;
                }
                exportModule(archive, module);
            }
            StepStatus status = skipped.isEmpty() ? StepStatus.DONE : StepStatus.WARNING;
            job.complete(StepKey.MODULES, status, moduleEntries.size() + " included, " + skipped.size() + " skipped");
        }

        private void exportModule(BackupArchiveWriter archive, RegistryModule module) throws IOException {
            Path temp = work.resolve(module.key() + ".bin");
            try {
                String token = client.serviceToken(module.key(), EXPORT_SCOPE);
                client.exportModule(module, token, temp, props.getMaxModuleSize().toBytes());
                String entry = "modules/" + module.key() + ".bin";
                BackupManifest.Entry written = archive.addFile(entry, temp);
                moduleEntries.add(new BackupManifest.ModuleEntry(module.key(), module.name(), module.version(),
                        entry));
                components.add(new Component("module:" + module.key(), ComponentKind.MODULE,
                        ComponentStatus.INCLUDED, module.version(), null, null, null, null, written.size(), null));
            } catch (BackupException ex) {
                log.warn("Module {} backup export failed: {} {}", module.key(), ex.code(), ex.getMessage());
                String reason = "Export failed: " + ex.getMessage();
                skipped.add(new BackupManifest.ModuleSkip(module.key(), module.name(), reason));
                warnings.add("Module " + module.key() + " was not included: " + ex.getMessage());
                components.add(new Component("module:" + module.key(), ComponentKind.MODULE, ComponentStatus.FAILED,
                        module.version(), null, null, null, null, null, reason));
            } finally {
                Files.deleteIfExists(temp);
            }
        }

        BackupApi.BackupFile fileMeta(String id) {
            return new BackupApi.BackupFile(id, id, 0, createdAt, options.createdBy(), options.encrypted(),
                    props.getPlatformVersion(), BackupManifest.FORMAT_VERSION, options.includeFiles(),
                    moduleEntries.stream().map(BackupManifest.ModuleEntry::key).toList(),
                    skipped.stream().map(BackupExporter::skip).toList(), List.copyOf(warnings));
        }
    }
}
