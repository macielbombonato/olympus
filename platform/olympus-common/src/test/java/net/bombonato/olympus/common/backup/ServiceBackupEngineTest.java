package net.bombonato.olympus.common.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class ServiceBackupEngineTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-21T12:00:00Z"), ZoneOffset.UTC);
    private static final BackupTables TABLES = BackupTables.of("auth", "tenant", "app_user");

    private final List<String> restored = new ArrayList<>();

    private BackupHooks hooks(String fingerprint) {
        return new BackupHooks() {
            @Override
            public Map<String, String> exportMetadata() {
                return Map.of("fp", fingerprint);
            }

            @Override
            public List<String> validateMetadata(Map<String, String> metadata) {
                return fingerprint.equals(metadata.get("fp")) ? List.of() : List.of("fingerprint differs");
            }

            @Override
            public void afterRestore() {
                restored.add("restored");
            }
        };
    }

    private static FakeBackupDatabase schema() {
        return new FakeBackupDatabase()
                .table("tenant", "id", "key")
                .table("app_user", "id", "tenant_id", "username", "bio");
    }

    private static FakeBackupDatabase source() {
        return schema()
                .row("tenant", "t1", "default")
                .row("tenant", "t2", "acme")
                .row("app_user", "u1", "t1", "rootuser", null)
                .row("app_user", "u2", "t2", "ada", "line1\nline2 \"quoted\" ünïcødé");
    }

    private ServiceBackupEngine engine(FakeBackupDatabase db, String fingerprint) {
        return new ServiceBackupEngine(TABLES, db, hooks(fingerprint), MAPPER, CLOCK, 1024 * 1024);
    }

    private byte[] export(FakeBackupDatabase db) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ServiceBackupInfo info = engine(db, "fp1").export(out);
        assertThat(info.service()).isEqualTo("auth");
        assertThat(info.schemaVersion()).isEqualTo(db.version);
        return out.toByteArray();
    }

    private static ByteArrayInputStream in(byte[] dump) {
        return new ByteArrayInputStream(dump);
    }

    @Test
    void roundTripIntoAnEmptyDatabaseRestoresEveryRow() {
        FakeBackupDatabase source = source();
        byte[] dump = export(source);
        assertThat(source.snapshots).isEqualTo(1);

        FakeBackupDatabase target = schema();
        ServiceImportReport report = engine(target, "fp1").importDump(in(dump), false);

        assertThat(report.applied()).isTrue();
        assertThat(report.rows()).isEqualTo(4);
        assertThat(report.backupSchemaVersion()).isEqualTo("3");
        assertThat(report.targetSchemaVersion()).isEqualTo("3");
        assertThat(report.warnings()).isEmpty();
        assertThat(report.tables()).extracting(ServiceImportReport.TableReport::name)
                .containsExactly("tenant", "app_user");
        assertThat(target.rows("tenant")).isEqualTo(source.rows("tenant"));
        assertThat(target.rows("app_user")).isEqualTo(source.rows("app_user"));
        assertThat(target.log).containsSubsequence("delete app_user", "delete tenant", "insert tenant 2",
                "insert app_user 2", "reset tenant", "reset app_user");
        assertThat(restored).containsExactly("restored");
    }

    @Test
    void restoreOverExistingDataReplacesItAndIsIdempotent() {
        byte[] dump = export(source());
        FakeBackupDatabase target = schema().row("tenant", "t9", "other").row("app_user", "u9", "t9", "eve", "x");

        engine(target, "fp1").importDump(in(dump), false);
        List<List<String>> first = target.rows("app_user");
        engine(target, "fp1").importDump(in(dump), false);

        assertThat(target.rows("tenant")).containsExactly(List.of("t1", "default"), List.of("t2", "acme"));
        assertThat(target.rows("app_user")).isEqualTo(first).hasSize(2);
    }

    @Test
    void dryRunValidatesWithoutChangingAnything() {
        byte[] dump = export(source());
        FakeBackupDatabase target = schema().row("tenant", "t9", "other");

        ServiceImportReport report = engine(target, "fp1").importDump(in(dump), true);

        assertThat(report.applied()).isFalse();
        assertThat(report.rows()).isEqualTo(4);
        assertThat(target.rows("tenant")).containsExactly(List.of("t9", "other"));
        assertThat(restored).isEmpty();
    }

    @Test
    void newerSchemaIsRejectedBeforeAnyChange() {
        FakeBackupDatabase newer = source();
        newer.version = "5";
        byte[] dump = export(newer);
        FakeBackupDatabase target = schema().row("tenant", "t9", "other");

        assertThatThrownBy(() -> engine(target, "fp1").importDump(in(dump), false))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.SCHEMA_TOO_NEW));
        assertThat(target.rows("tenant")).containsExactly(List.of("t9", "other"));
    }

    @Test
    void olderSchemaMapsColumnsByNameAndWarns() {
        FakeBackupDatabase old = new FakeBackupDatabase()
                .table("tenant", "id", "key", "legacy")
                .table("app_user", "id", "tenant_id", "username")
                .table("dropped", "id")
                .row("tenant", "t1", "default", "gone")
                .row("app_user", "u1", "t1", "rootuser")
                .row("dropped", "d1");
        old.version = "2";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new ServiceBackupEngine(BackupTables.of("auth", "tenant", "app_user", "dropped"), old, null, MAPPER, CLOCK,
                1024).export(out);
        FakeBackupDatabase target = schema();

        ServiceImportReport report = engine(target, "fp1").importDump(in(out.toByteArray()), false);

        assertThat(target.rows("tenant")).containsExactly(List.of("t1", "default"));
        assertThat(target.rows("app_user")).containsExactly(Arrays.asList("u1", "t1", "rootuser", null));
        assertThat(report.tables().get(0).skippedColumns()).containsExactly("legacy");
        assertThat(report.warnings()).anyMatch(w -> w.contains("older"))
                .anyMatch(w -> w.contains("legacy"))
                .anyMatch(w -> w.contains("dropped"))
                .anyMatch(w -> w.contains("fingerprint differs"));
    }

    @Test
    void tableMissingFromTheDumpIsLeftEmptyWithAWarning() {
        FakeBackupDatabase partial = new FakeBackupDatabase().table("tenant", "id", "key").row("tenant", "t1", "k");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new ServiceBackupEngine(BackupTables.of("auth", "tenant"), partial, null, MAPPER, CLOCK, 1024).export(out);
        FakeBackupDatabase target = schema().row("app_user", "u9", "t9", "eve", null);

        ServiceImportReport report = engine(target, "fp1").importDump(in(out.toByteArray()), false);

        assertThat(target.rows("app_user")).isEmpty();
        assertThat(report.warnings()).anyMatch(w -> w.contains("app_user is not in the backup"));
    }

    @Test
    void manyRowsAreInsertedInBatches() {
        FakeBackupDatabase source = schema();
        for (int i = 0; i < ServiceBackupEngine.BATCH_SIZE + 10; i++) {
            source.row("tenant", "t" + i, "k" + i);
        }
        byte[] dump = export(source);
        FakeBackupDatabase target = schema();

        engine(target, "fp1").importDump(in(dump), false);

        assertThat(target.rows("tenant")).hasSize(ServiceBackupEngine.BATCH_SIZE + 10);
        assertThat(target.insertCalls).isEqualTo(2);
    }

    @Test
    void databaseRejectionBecomesAnInvalidDumpAndRollsBack() {
        byte[] dump = export(source());
        FakeBackupDatabase target = schema().row("tenant", "t9", "other");
        target.failInsert = true;

        assertThatThrownBy(() -> engine(target, "fp1").importDump(in(dump), false))
                .isInstanceOfSatisfying(BackupException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(BackupErrorCode.INVALID_DUMP);
                    assertThat(ex.getMessage()).contains("tenant").contains("duplicate key").doesNotContain("DETAIL");
                });
        assertThat(target.rows("tenant")).containsExactly(List.of("t9", "other"));
        assertThat(restored).isEmpty();
    }

    @Test
    void dumpOfAnotherServiceIsRejected() {
        byte[] dump = export(source());
        ServiceBackupEngine registry = new ServiceBackupEngine(BackupTables.of("registry", "tenant"), schema(), null,
                MAPPER, CLOCK, 1024);

        assertThatThrownBy(() -> registry.importDump(in(dump), true))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.INVALID_DUMP));
    }

    @Test
    void tableWithoutSharedColumnsIsRejected() {
        String dump = header("3") + "{\"type\":\"table\",\"name\":\"tenant\",\"columns\":[\"nope\"]}\n"
                + "{\"type\":\"tableEnd\",\"name\":\"tenant\",\"rows\":0}\n{\"type\":\"end\",\"tables\":1,\"rows\":0}\n";

        assertInvalid(dump, "shares no column");
    }

    @Test
    void duplicateTableIsRejected() {
        String table = "{\"type\":\"table\",\"name\":\"tenant\",\"columns\":[\"id\"]}\n"
                + "{\"type\":\"tableEnd\",\"name\":\"tenant\",\"rows\":0}\n";
        assertInvalid(header("3") + table + table + "{\"type\":\"end\",\"tables\":2,\"rows\":0}\n", "twice");
    }

    @Test
    void headerWithoutOrWithInvalidSchemaVersionIsRejected() {
        String end = "{\"type\":\"end\",\"tables\":0,\"rows\":0}\n";
        assertInvalid(header(" ") + end, "no schema version");
        assertInvalid(header("v-x") + end, "invalid schema version");
        assertInvalid("{\"type\":\"header\",\"format\":\"olympus-service-dump\",\"formatVersion\":1,"
                + "\"service\":\"auth\",\"meta\":{}}\n" + end, "no schema version");
    }

    @Test
    void missingFlywayHistoryOrTableIsAnInternalError() {
        FakeBackupDatabase noFlyway = source();
        noFlyway.version = null;
        assertThatThrownBy(() -> engine(noFlyway, "fp").export(new ByteArrayOutputStream()))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.code()).isEqualTo(BackupErrorCode.INTERNAL));

        FakeBackupDatabase missingTable = new FakeBackupDatabase().table("tenant", "id");
        assertThatThrownBy(() -> engine(missingTable, "fp").export(new ByteArrayOutputStream()))
                .isInstanceOfSatisfying(BackupException.class,
                        ex -> assertThat(ex.getMessage()).contains("app_user"));
    }

    @Test
    void infoAndDefaultHooks() {
        ServiceBackupEngine plain = new ServiceBackupEngine(TABLES, source(), null, MAPPER, CLOCK, 1024);
        assertThat(plain.info().tables()).containsExactly("tenant", "app_user");
        assertThat(plain.service()).isEqualTo("auth");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        plain.export(out);
        assertThat(plain.importDump(in(out.toByteArray()), false).warnings()).isEmpty();
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("\"meta\":{}");
    }

    @Test
    void firstLineOfTheRootCause() {
        assertThat(ServiceBackupEngine.firstLine(new RuntimeException("outer", new IllegalStateException("a\nb"))))
                .isEqualTo("a");
        assertThat(ServiceBackupEngine.firstLine(new RuntimeException((String) null)))
                .isEqualTo("RuntimeException");
    }

    private static String header(String version) {
        return "{\"type\":\"header\",\"format\":\"olympus-service-dump\",\"formatVersion\":1,\"service\":\"auth\","
                + "\"schemaVersion\":\"" + version + "\",\"meta\":{}}\n";
    }

    private void assertInvalid(String dump, String message) {
        ServiceBackupEngine engine = engine(schema(), "fp1");
        assertThatThrownBy(() -> engine.importDump(in(dump.getBytes(StandardCharsets.UTF_8)), true))
                .isInstanceOfSatisfying(BackupException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(BackupErrorCode.INVALID_DUMP);
                    assertThat(ex.getMessage()).contains(message);
                });
    }
}
