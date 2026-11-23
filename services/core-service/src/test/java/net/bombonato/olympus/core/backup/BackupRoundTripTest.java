package net.bombonato.olympus.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import net.bombonato.olympus.common.backup.BackupErrorCode;
import net.bombonato.olympus.common.backup.BackupException;
import net.bombonato.olympus.common.backup.DumpReader;
import net.bombonato.olympus.common.backup.DumpWriter;
import net.bombonato.olympus.common.backup.ServiceBackupEngine;
import net.bombonato.olympus.common.backup.ServiceBackupInfo;
import net.bombonato.olympus.common.backup.ServiceImportReport;
import net.bombonato.olympus.core.backup.BackupApi.ComponentKind;
import net.bombonato.olympus.core.backup.BackupApi.ComponentStatus;
import net.bombonato.olympus.core.backup.BackupApi.JobType;
import net.bombonato.olympus.core.backup.BackupApi.Report;
import net.bombonato.olympus.core.backup.BackupApi.StepKey;
import net.bombonato.olympus.core.backup.BackupApi.StepStatus;
import net.bombonato.olympus.core.backup.PlatformClient.Capability;
import net.bombonato.olympus.core.backup.PlatformClient.RegistryModule;

class BackupRoundTripTest {

    static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
    static final char[] PASSWORD = "correct horse battery".toCharArray();
    static final RegistryModule CRM = new RegistryModule("crm", "CRM", "1.2", "http://crm", true, "UP", null,
            new Capability(true, "/internal/e", "/internal/i", null));
    static final RegistryModule OLD = new RegistryModule("old", "Old", "0.1", "http://old", true, "UP", null,
            new Capability(false, null, null, "Declared without backup support"));
    static final RegistryModule LEGACY = new RegistryModule("legacy", "Legacy", "0.1", "http://legacy", false, "DOWN",
            null, null);

    /** A platform database held in memory, dumped and restored through the real NDJSON format. */
    static final class FakeService implements ServiceEndpoint {

        final String name;
        String schema = "3";
        Map<String, List<String>> tables = new LinkedHashMap<>();
        boolean truncate;
        boolean failRealImport;
        boolean failDryRun;
        int realImports;

        FakeService(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public ServiceBackupInfo info() {
            return new ServiceBackupInfo(name, schema, List.copyOf(tables.keySet()));
        }

        @Override
        public void export(OutputStream out) {
            DumpWriter writer = new DumpWriter(out, MAPPER);
            writer.header(name, schema, Instant.EPOCH, Map.of());
            long rows = 0;
            for (Map.Entry<String, List<String>> table : tables.entrySet()) {
                writer.beginTable(table.getKey(), List.of("value"));
                if (truncate) {
                    return;
                }
                for (String value : table.getValue()) {
                    writer.row(new String[] {value});
                }
                writer.endTable(table.getKey(), table.getValue().size());
                rows += table.getValue().size();
            }
            writer.end(tables.size(), rows);
        }

        @Override
        public ServiceImportReport importDump(Path dump, boolean dryRun) throws IOException {
            if (dryRun && failDryRun || !dryRun && failRealImport) {
                throw new BackupException(BackupErrorCode.INVALID_DUMP, name + " refused the data");
            }
            Map<String, List<String>> loaded = new LinkedHashMap<>();
            String backupSchema;
            long rows = 0;
            try (InputStream in = Files.newInputStream(dump)) {
                DumpReader reader = new DumpReader(in, MAPPER);
                DumpReader.Header header = (DumpReader.Header) reader.next();
                backupSchema = header.schemaVersion();
                String current = null;
                for (DumpReader.Event event = reader.next(); event != null; event = reader.next()) {
                    switch (event) {
                        case DumpReader.TableStart start -> {
                            current = start.name();
                            loaded.put(current, new ArrayList<>());
                        }
                        case DumpReader.Row row -> {
                            loaded.get(current).add(row.values()[0]);
                            rows++;
                        }
                        case DumpReader.TableEnd end -> current = null;
                        case DumpReader.Header other -> throw new IllegalStateException("second header");
                    }
                }
            }
            if (!dryRun) {
                tables = loaded;
                realImports++;
            }
            List<ServiceImportReport.TableReport> reports = loaded.entrySet().stream()
                    .map(e -> new ServiceImportReport.TableReport(e.getKey(), e.getValue().size(), List.of()))
                    .toList();
            return new ServiceImportReport(name, backupSchema, schema, !dryRun, rows, reports,
                    "core".equals(name) ? List.of("column legacy ignored") : List.of());
        }
    }

    @TempDir
    Path dir;

    private final FakeService auth = new FakeService("auth");
    private final FakeService registry = new FakeService("registry");
    private final FakeService core = new FakeService("core");
    private final PlatformClient client = mock(PlatformClient.class);
    private final BackupProperties props = new BackupProperties();
    private Path files;
    private BackupStorage storage;
    private BackupExporter exporter;
    private BackupRestorer restorer;

    @BeforeEach
    void setUp() throws IOException {
        props.setPbkdf2Iterations(1_000);
        props.setPlatformVersion("9.9.9");
        files = dir.resolve("files");
        storage = new BackupStorage(dir.resolve("store"), files, MAPPER, Clock.systemUTC());
        List<ServiceEndpoint> services = List.of(auth, registry, core);
        exporter = new BackupExporter(services, client, storage, props, files, MAPPER, Clock.systemUTC());
        restorer = new BackupRestorer(services, client, storage, props, files, MAPPER);

        auth.tables.put("tenant", new ArrayList<>(List.of("default", "acme")));
        auth.tables.put("app_user", new ArrayList<>(List.of("rootuser", "ada")));
        registry.tables.put("module", new ArrayList<>(List.of("crm")));
        core.tables.put("stored_file", new ArrayList<>(List.of("a.txt")));
        Files.createDirectories(files.resolve("acme/2026"));
        Files.writeString(files.resolve("a.txt"), "alpha");
        Files.writeString(files.resolve("acme/2026/b.bin"), "bravo");

        when(client.modules()).thenReturn(List.of(CRM, OLD, LEGACY));
        when(client.serviceToken(anyString(), anyString())).thenReturn("svc-token");
        when(client.exportModule(eq(CRM), eq("svc-token"), any(Path.class), anyLong())).thenAnswer(inv -> {
            Files.writeString(inv.getArgument(2), "crm-data");
            return 8L;
        });
        when(client.importModule(any(), anyString(), any(Path.class), anyBoolean()))
                .thenReturn(MAPPER.createObjectNode());
        when(client.refreshGatewayRoutes()).thenReturn(true);
        when(client.healthCheck()).thenReturn(List.of(CRM));
    }

    private static BackupJob job(JobType type) {
        return new BackupJob("job", type, "ada", Clock.systemUTC());
    }

    private BackupStorage.Stored export(char[] password, boolean files, boolean modules) {
        return exporter.run(job(JobType.EXPORT), new BackupExporter.Options(password, files, modules, "ada"));
    }

    private Report restore(Path archive, char[] password, boolean dryRun) {
        return restorer.run(job(dryRun ? JobType.VALIDATE : JobType.RESTORE), archive,
                new BackupRestorer.Options(password, dryRun));
    }

    private void wipe() throws IOException {
        auth.tables = new LinkedHashMap<>();
        registry.tables = new LinkedHashMap<>();
        core.tables = new LinkedHashMap<>();
        BackupStorage.deleteTree(files);
        Files.createDirectories(files.resolve("orphan/dir"));
        Files.writeString(files.resolve("orphan/dir/stale.txt"), "stale");
    }

    private Map<String, List<String>> snapshot(FakeService service) {
        return new LinkedHashMap<>(service.tables);
    }

    private static BackupException failure(Runnable action) {
        try {
            action.run();
        } catch (BackupException ex) {
            return ex;
        }
        throw new AssertionError("expected a BackupException");
    }

    @Test
    void encryptedBackupRestoresIntoAnEmptyInstanceAndCanBeRepeated() throws IOException {
        Map<String, List<String>> authBefore = snapshot(auth);
        BackupJob exportJob = job(JobType.EXPORT);
        BackupStorage.Stored stored = exporter.run(exportJob, new BackupExporter.Options(PASSWORD, true, true, "ada"));

        assertThat(stored.meta().encrypted()).isTrue();
        assertThat(stored.path().getFileName().toString()).endsWith(".zip.enc");
        assertThat(stored.meta().modulesIncluded()).containsExactly("crm");
        assertThat(stored.meta().modulesSkipped()).extracting(BackupApi.ModuleSkip::key).containsExactly("old",
                "legacy");
        assertThat(stored.meta().modulesSkipped().get(0).reason()).isEqualTo("Declared without backup support");
        assertThat(exportJob.view().backupId()).isEqualTo(stored.meta().id());
        assertThat(exportJob.view().report().components()).extracting(BackupApi.Component::name)
                .containsExactly("auth", "registry", "core", "files", "module:crm");
        assertThat(exportJob.view().steps()).filteredOn(s -> s.key() == StepKey.MODULES).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo(StepStatus.WARNING));
        assertThat(Files.readAllBytes(stored.path())).startsWith(BackupCrypto.MAGIC);
        try (Stream<Path> leftovers = Files.list(dir.resolve("store/work"))) {
            assertThat(leftovers).isEmpty();
        }

        wipe();
        Report dryRun = restore(stored.path(), PASSWORD, true);

        assertThat(dryRun.sessionInvalidated()).isFalse();
        assertThat(dryRun.encrypted()).isTrue();
        assertThat(dryRun.platformVersion()).isEqualTo("9.9.9");
        assertThat(dryRun.warnings()).containsExactly("core: column legacy ignored");
        assertThat(dryRun.components()).extracting(BackupApi.Component::status).containsOnly(ComponentStatus.VALID);
        assertThat(auth.tables).isEmpty();
        assertThat(files.resolve("orphan/dir/stale.txt")).exists();
        verify(client).importModule(eq(CRM), eq("svc-token"), any(Path.class), eq(true));

        BackupJob restoreJob = job(JobType.RESTORE);
        Report restored = restorer.run(restoreJob, stored.path(), new BackupRestorer.Options(PASSWORD, false));

        assertThat(restored.sessionInvalidated()).isTrue();
        assertThat(auth.tables).isEqualTo(authBefore);
        assertThat(registry.tables).containsEntry("module", List.of("crm"));
        assertThat(Files.readString(files.resolve("a.txt"))).isEqualTo("alpha");
        assertThat(Files.readString(files.resolve("acme/2026/b.bin"))).isEqualTo("bravo");
        assertThat(files.resolve("orphan")).doesNotExist();
        assertThat(restored.components()).filteredOn(c -> c.kind() == ComponentKind.FILES).singleElement()
                .satisfies(c -> {
                    assertThat(c.status()).isEqualTo(ComponentStatus.RESTORED);
                    assertThat(c.files()).isEqualTo(2);
                    assertThat(c.bytes()).isEqualTo(10);
                });
        assertThat(restored.modulesWithoutBackup()).extracting(BackupApi.ModuleSkip::key).containsExactly("old",
                "legacy");
        assertThat(restored.modulesWithoutBackup().get(1).reason())
                .isEqualTo("The module does not implement the backup contract");
        verify(client).importModule(eq(CRM), eq("svc-token"), any(Path.class), eq(false));
        verify(client).refreshGatewayRoutes();
        assertThat(restoreJob.view().steps()).filteredOn(s -> s.key() == StepKey.HEALTH).singleElement()
                .satisfies(s -> assertThat(s.status()).isEqualTo(StepStatus.DONE));

        Report again = restore(stored.path(), PASSWORD, false);
        assertThat(again.sessionInvalidated()).isTrue();
        assertThat(auth.tables).isEqualTo(authBefore);
        assertThat(auth.realImports).isEqualTo(2);
    }

    @Test
    void restoreOverExistingDataReplacesIt() {
        BackupStorage.Stored stored = export(null, true, false);
        auth.tables.get("app_user").add("intruder");
        core.tables.put("audit_event", List.of("x"));

        restore(stored.path(), null, false);

        assertThat(auth.tables.get("app_user")).containsExactly("rootuser", "ada");
        assertThat(core.tables).doesNotContainKey("audit_event");
        assertThat(stored.meta().encrypted()).isFalse();
    }

    @Test
    void encryptedBackupsNeedTheRightPassword() {
        BackupStorage.Stored stored = export(PASSWORD, false, false);

        assertThat(failure(() -> restore(stored.path(), "wrong password!".toCharArray(), true)).code())
                .isEqualTo(BackupErrorCode.WRONG_PASSWORD);
        assertThat(failure(() -> restore(stored.path(), null, true)).code())
                .isEqualTo(BackupErrorCode.PASSWORD_REQUIRED);
    }

    @Test
    void backupsWithoutFilesOrModulesKeepWhatIsThere() throws IOException {
        BackupStorage.Stored stored = export(null, false, false);
        Files.writeString(files.resolve("new.txt"), "kept");

        BackupJob restoreJob = job(JobType.RESTORE);
        Report report = restorer.run(restoreJob, stored.path(), new BackupRestorer.Options(null, false));

        assertThat(files.resolve("new.txt")).exists();
        assertThat(report.warnings()).anyMatch(w -> w.contains("existing files were kept"))
                .anyMatch(w -> w.contains("3 module(s) have no data"));
        assertThat(report.modulesWithoutBackup()).extracting(BackupApi.ModuleSkip::reason)
                .containsExactly("Not included in this backup", "Declared without backup support",
                        "The module does not implement the backup contract");
        assertThat(report.components()).filteredOn(c -> c.kind() == ComponentKind.FILES).singleElement()
                .satisfies(c -> assertThat(c.status()).isEqualTo(ComponentStatus.SKIPPED));
        verify(client, never()).exportModule(any(), any(), any(), anyLong());
        verify(client, never()).importModule(any(), any(), any(), anyBoolean());
    }

    @Test
    void dataFromANewerSchemaIsRefused() {
        auth.schema = "5";
        BackupStorage.Stored stored = export(null, true, true);
        auth.schema = "3";
        Map<String, List<String>> before = snapshot(auth);

        BackupException ex = failure(() -> restore(stored.path(), null, false));

        assertThat(ex.code()).isEqualTo(BackupErrorCode.SCHEMA_TOO_NEW);
        assertThat(auth.tables).isEqualTo(before);
        assertThat(auth.realImports).isZero();
    }

    @Test
    void anOlderSchemaIsAccepted() {
        auth.schema = "2";
        BackupStorage.Stored stored = export(null, false, false);
        auth.schema = "3";
        assertThat(restore(stored.path(), null, true).components()).hasSize(4);
    }

    @Test
    void aFailingServiceAbortsTheExportWithoutLeavingFiles() throws IOException {
        registry.truncate = true;

        BackupException ex = failure(() -> export(PASSWORD, true, true));

        assertThat(ex.code()).isEqualTo(BackupErrorCode.SERVICE_UNAVAILABLE);
        assertThat(storage.list()).isEmpty();
        try (Stream<Path> left = Files.list(dir.resolve("store/backups"))) {
            assertThat(left).isEmpty();
        }
    }

    @Test
    void moduleProblemsDuringExportAreWarnings() throws IOException {
        doThrow(new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, "module crm is unreachable"))
                .when(client).exportModule(eq(CRM), anyString(), any(Path.class), anyLong());
        Files.writeString(files.resolve("with space.txt"), "x");

        BackupJob exportJob = job(JobType.EXPORT);
        BackupStorage.Stored stored = exporter.run(exportJob, new BackupExporter.Options(null, true, true, "ada"));

        assertThat(stored.meta().modulesIncluded()).isEmpty();
        assertThat(stored.meta().modulesSkipped()).extracting(BackupApi.ModuleSkip::key).contains("crm");
        assertThat(stored.meta().warnings()).anyMatch(w -> w.contains("crm was not included"))
                .anyMatch(w -> w.contains("unsupported name"));
        assertThat(exportJob.view().report().components()).filteredOn(c -> c.name().equals("module:crm"))
                .singleElement().satisfies(c -> assertThat(c.status()).isEqualTo(ComponentStatus.FAILED));

        when(client.modules()).thenThrow(new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, "registry down"));
        BackupStorage.Stored noList = export(null, false, true);
        assertThat(noList.meta().warnings()).singleElement().asString().contains("Module list unavailable");
    }

    @Test
    void missingFilesDirectoryExportsNoFiles() {
        BackupStorage.deleteTree(files);
        BackupJob exportJob = job(JobType.EXPORT);
        exporter.run(exportJob, new BackupExporter.Options(null, true, false, "ada"));
        assertThat(exportJob.view().report().components()).filteredOn(c -> c.kind() == ComponentKind.FILES)
                .singleElement().satisfies(c -> assertThat(c.files()).isZero());
    }

    @Test
    void retentionRunsAfterEachExport() {
        props.setRetentionCount(1);
        export(null, false, false);
        String newest = export(null, false, false).meta().id();
        assertThat(storage.list()).extracting(BackupApi.BackupFile::id).containsExactly(newest);
    }

    @Test
    void aFailureMidRestoreSaysWhatWasAlreadyRestored() {
        BackupStorage.Stored stored = export(null, false, false);
        registry.failRealImport = true;

        BackupException ex = failure(() -> restore(stored.path(), null, false));

        assertThat(ex.code()).isEqualTo(BackupErrorCode.INVALID_DUMP);
        assertThat(ex.getMessage()).contains("Already restored: auth").contains("safe to repeat");
        assertThat(auth.realImports).isEqualTo(1);
        assertThat(core.realImports).isZero();

        auth.failRealImport = true;
        registry.failRealImport = false;
        BackupException first = failure(() -> restore(stored.path(), null, false));
        assertThat(first.getMessage()).doesNotContain("Already restored");
    }

    @Test
    void aServiceRejectingTheDryRunStopsBeforeAnyChange() {
        BackupStorage.Stored stored = export(null, false, false);
        core.failDryRun = true;

        assertThat(failure(() -> restore(stored.path(), null, false)).code()).isEqualTo(BackupErrorCode.INVALID_DUMP);
        assertThat(auth.realImports).isZero();
    }

    @Test
    void moduleProblemsDuringRestoreAreWarnings() {
        BackupStorage.Stored stored = export(null, true, true);
        when(client.importModule(eq(CRM), anyString(), any(Path.class), eq(true)))
                .thenThrow(new BackupException(BackupErrorCode.CORRUPTED, "bad data"));
        when(client.importModule(eq(CRM), anyString(), any(Path.class), eq(false)))
                .thenThrow(new BackupException(BackupErrorCode.CORRUPTED, "bad data"));
        when(client.refreshGatewayRoutes()).thenReturn(false);
        RegistryModule down = new RegistryModule("crm", "CRM", "1.2", "http://crm", true, "DOWN", "timeout",
                CRM.backup());
        when(client.healthCheck()).thenReturn(List.of(down, LEGACY));

        Report dryRun = restore(stored.path(), null, true);
        assertThat(dryRun.components()).filteredOn(c -> c.name().equals("module:crm")).singleElement()
                .satisfies(c -> assertThat(c.status()).isEqualTo(ComponentStatus.FAILED));

        BackupJob restoreJob = job(JobType.RESTORE);
        Report report = restorer.run(restoreJob, stored.path(), new BackupRestorer.Options(null, false));

        assertThat(report.warnings()).anyMatch(w -> w.contains("could not restore its data"))
                .anyMatch(w -> w.contains("did not confirm the route refresh"))
                .anyMatch(w -> w.equals("Modules not healthy after the restore: crm"));
        assertThat(restoreJob.view().steps()).filteredOn(s -> s.status() == StepStatus.WARNING)
                .extracting(BackupApi.Step::key)
                .contains(StepKey.RESTORE_MODULES, StepKey.REFRESH, StepKey.HEALTH);
    }

    @Test
    void modulesThatAreGoneAtRestoreTimeAreReported() {
        BackupStorage.Stored stored = export(null, false, true);
        when(client.modules()).thenReturn(List.of());
        when(client.healthCheck()).thenThrow(new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, "registry"));

        Report dryRun = restore(stored.path(), null, true);
        assertThat(dryRun.components()).filteredOn(c -> c.name().equals("module:crm")).singleElement()
                .satisfies(c -> assertThat(c.status()).isEqualTo(ComponentStatus.SKIPPED));

        Report report = restore(stored.path(), null, false);
        assertThat(report.warnings()).anyMatch(w -> w.contains("crm is not reachable"))
                .anyMatch(w -> w.contains("health re-check failed"));

        when(client.modules()).thenThrow(new BackupException(BackupErrorCode.SERVICE_UNAVAILABLE, "registry"));
        assertThat(restore(stored.path(), null, false).warnings()).anyMatch(w -> w.contains("Module list unavailable"));
    }

    // ---- tampered archives -------------------------------------------------------------------------------------

    private Map<String, byte[]> read(Path zip) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private Path write(Map<String, byte[]> entries) throws IOException {
        Path target = Files.createTempFile(dir, "tampered", ".zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return target;
    }

    private Path tamper(Consumer<Map<String, byte[]>> change) throws IOException {
        Map<String, byte[]> entries = read(export(null, true, true).path());
        change.accept(entries);
        return write(entries);
    }

    private Path tamperManifest(Consumer<ObjectNode> change) throws IOException {
        return tamper(entries -> {
            try {
                ObjectNode manifest = (ObjectNode) MAPPER.readTree(entries.get(BackupManifest.ENTRY_NAME));
                change.accept(manifest);
                entries.put(BackupManifest.ENTRY_NAME, MAPPER.writeValueAsBytes(manifest));
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    private BackupErrorCode codeOf(Path archive) {
        return failure(() -> restore(archive, null, true)).code();
    }

    @Test
    void modifiedEntriesFailTheChecksum() throws IOException {
        Path modified = tamper(e -> e.put("services/auth.ndjson",
                new String(e.get("services/auth.ndjson"), StandardCharsets.UTF_8).replace("ada", "eve")
                        .getBytes(StandardCharsets.UTF_8)));
        assertThat(codeOf(modified)).isEqualTo(BackupErrorCode.CHECKSUM_MISMATCH);

        Path extra = tamper(e -> e.put("files/injected.txt", new byte[] {1}));
        assertThat(failure(() -> restore(extra, null, true)).getMessage()).contains("not listed");

        Path missing = tamper(e -> e.remove("files/a.txt"));
        assertThat(codeOf(missing)).isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(auth.realImports).isZero();
    }

    @Test
    void invalidManifestsAreRejected() throws IOException {
        assertThat(codeOf(tamper(e -> e.remove(BackupManifest.ENTRY_NAME)))).isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(codeOf(tamper(e -> e.put(BackupManifest.ENTRY_NAME, "{".getBytes(StandardCharsets.UTF_8)))))
                .isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(codeOf(tamperManifest(m -> m.put("format", "something-else"))))
                .isEqualTo(BackupErrorCode.UNSUPPORTED_FORMAT);
        assertThat(codeOf(tamperManifest(m -> m.put("formatVersion", 2)))).isEqualTo(BackupErrorCode.UNSUPPORTED_FORMAT);
        assertThat(codeOf(tamperManifest(m -> m.put("formatVersion", 0)))).isEqualTo(BackupErrorCode.UNSUPPORTED_FORMAT);
        assertThat(codeOf(tamperManifest(m -> ((ArrayNode) m.get("services")).remove(0))))
                .isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(codeOf(tamperManifest(m -> ((ObjectNode) m.get("modules").get(0)).put("entry", "modules/x.bin"))))
                .isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(codeOf(tamperManifest(m -> ((ObjectNode) m.get("services").get(0)).putNull("schemaVersion"))))
                .isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(codeOf(tamperManifest(m -> ((ObjectNode) m.get("services").get(0)).put("schemaVersion", "v1"))))
                .isEqualTo(BackupErrorCode.CORRUPTED);
        assertThat(codeOf(tamperManifest(m -> m.putNull("entries")))).isEqualTo(BackupErrorCode.CHECKSUM_MISMATCH);
    }

    @Test
    void notAZipIsCorrupted() throws IOException {
        Path garbage = Files.writeString(dir.resolve("garbage.zip"), "this is not a backup");
        assertThat(codeOf(garbage)).isEqualTo(BackupErrorCode.CORRUPTED);
    }

    @Test
    void endpointsDelegate() throws IOException {
        PlatformClient remoteClient = mock(PlatformClient.class);
        ServiceBackupInfo info = new ServiceBackupInfo("auth", "3", List.of());
        when(remoteClient.serviceInfo("auth", "http://auth")).thenReturn(info);
        ServiceEndpoint remote = ServiceEndpoint.remote("auth", "http://auth", remoteClient);
        Path dump = Files.writeString(dir.resolve("d.ndjson"), "x");
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        assertThat(remote.name()).isEqualTo("auth");
        assertThat(remote.info()).isSameAs(info);
        remote.export(out);
        remote.importDump(dump, true);
        verify(remoteClient).exportService("auth", "http://auth", out);
        verify(remoteClient).importService("auth", "http://auth", dump, true);

        ServiceBackupEngine engine = mock(ServiceBackupEngine.class);
        when(engine.service()).thenReturn("core");
        when(engine.info()).thenReturn(info);
        doAnswer(inv -> null).when(engine).export(out);
        ServiceEndpoint local = ServiceEndpoint.local(engine);
        assertThat(local.name()).isEqualTo("core");
        assertThat(local.info()).isSameAs(info);
        local.export(out);
        local.importDump(dump, false);
        verify(engine).export(out);
        verify(engine).importDump(any(InputStream.class), eq(false));
    }

    @Test
    void largeModuleExportsAreBoundedByTheConfiguredLimit() throws IOException {
        props.setMaxModuleSize(DataSize.ofBytes(3));
        export(null, false, true);
        verify(client).exportModule(eq(CRM), eq("svc-token"), any(Path.class), eq(3L));
    }
}
