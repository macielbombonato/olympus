package net.bombonato.olympus.common.backup;

import java.io.InputStream;
import java.io.OutputStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.dao.DataAccessException;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Exports the allowlisted tables of one service as a {@link DumpWriter} stream and restores such a stream:
 * all allowlisted tables are emptied (children first) and reloaded in one transaction, with parameterized inserts
 * restricted to columns that exist in this database; sequences are then moved past the restored values.
 * A dry run executes exactly the same statements and rolls back, so constraint problems surface before anything
 * is replaced.
 */
public class ServiceBackupEngine {

    static final int BATCH_SIZE = 500;

    private final BackupTables tables;
    private final BackupDatabase database;
    private final BackupHooks hooks;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final int maxLineBytes;

    public ServiceBackupEngine(BackupTables tables, BackupDatabase database, BackupHooks hooks, ObjectMapper mapper,
            Clock clock, int maxLineBytes) {
        this.tables = tables;
        this.database = database;
        this.hooks = hooks == null ? new BackupHooks() { } : hooks;
        this.mapper = mapper;
        this.clock = clock;
        this.maxLineBytes = maxLineBytes;
    }

    public String service() {
        return tables.service();
    }

    public ServiceBackupInfo info() {
        return new ServiceBackupInfo(tables.service(), database.schemaVersion(), tables.tables());
    }

    /** Writes a consistent snapshot of every allowlisted table to {@code out}. */
    public ServiceBackupInfo export(OutputStream out) {
        return database.inSnapshot(() -> {
            String version = requireSchemaVersion();
            DumpWriter writer = new DumpWriter(out, mapper);
            writer.header(tables.service(), version, clock.instant(), hooks.exportMetadata());
            long total = 0;
            for (String table : tables.tables()) {
                List<BackupDatabase.Column> columns = requireColumns(table);
                writer.beginTable(table, columns.stream().map(BackupDatabase.Column::name).toList());
                long[] count = {0};
                database.readRows(table, columns, values -> {
                    writer.row(values);
                    count[0]++;
                });
                writer.endTable(table, count[0]);
                total += count[0];
            }
            writer.end(tables.tables().size(), total);
            return new ServiceBackupInfo(tables.service(), version, tables.tables());
        });
    }

    /** Validates ({@code dryRun}) or replaces every allowlisted table with the content of the dump. */
    public ServiceImportReport importDump(InputStream in, boolean dryRun) {
        String target = requireSchemaVersion();
        ImportRun run = new ImportRun(new DumpReader(in, mapper, maxLineBytes), target);
        ServiceImportReport report;
        try {
            report = database.inTransaction(dryRun, () -> run.execute(!dryRun));
        } catch (DataAccessException ex) {
            throw new BackupException(BackupErrorCode.INVALID_DUMP,
                    "Database rejected the data of table " + run.currentTable + ": " + firstLine(ex), ex);
        }
        if (!dryRun) {
            hooks.afterRestore();
        }
        return report;
    }

    private String requireSchemaVersion() {
        String version = database.schemaVersion();
        if (version == null) {
            throw new BackupException(BackupErrorCode.INTERNAL,
                    "Service " + tables.service() + " has no applied Flyway migration");
        }
        return version;
    }

    private List<BackupDatabase.Column> requireColumns(String table) {
        List<BackupDatabase.Column> columns = database.columns(table);
        if (columns.isEmpty()) {
            throw new BackupException(BackupErrorCode.INTERNAL, "Allowlisted table " + table + " does not exist");
        }
        return columns;
    }

    static String firstLine(Throwable ex) {
        Throwable cause = ex;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }

    private final class ImportRun {

        private final DumpReader reader;
        private final String targetVersion;
        private final List<String> warnings = new ArrayList<>();
        private final List<ServiceImportReport.TableReport> reports = new ArrayList<>();
        private final Set<String> seen = new HashSet<>();
        private String currentTable = "-";

        ImportRun(DumpReader reader, String targetVersion) {
            this.reader = reader;
            this.targetVersion = targetVersion;
        }

        ServiceImportReport execute(boolean applied) {
            DumpReader.Header header = (DumpReader.Header) reader.next();
            String backupVersion = checkHeader(header);
            List<String> reversed = new ArrayList<>(tables.tables());
            Collections.reverse(reversed);
            for (String table : reversed) {
                currentTable = table;
                database.deleteAll(table);
            }
            long total = 0;
            DumpReader.Event event;
            TableLoad load = null;
            while ((event = reader.next()) != null) {
                switch (event) {
                    case DumpReader.TableStart start -> load = startTable(start);
                    case DumpReader.Row row -> load.add(row.values());
                    case DumpReader.TableEnd ignored -> {
                        total += load.finish();
                        load = null;
                    }
                    case DumpReader.Header ignored -> throw BackupException.invalidDump("Duplicate dump header");
                }
            }
            for (String table : tables.tables()) {
                if (!seen.contains(table)) {
                    warnings.add("Table " + table + " is not in the backup; it was left empty");
                }
                currentTable = table;
                database.resetSequences(table, requireColumns(table));
            }
            return new ServiceImportReport(tables.service(), backupVersion, targetVersion, applied, total,
                    List.copyOf(reports), List.copyOf(warnings));
        }

        private String checkHeader(DumpReader.Header header) {
            if (!tables.service().equals(header.service())) {
                throw BackupException.invalidDump("The dump belongs to service " + header.service()
                        + ", not " + tables.service());
            }
            String backupVersion = header.schemaVersion();
            if (backupVersion == null || backupVersion.isBlank()) {
                throw BackupException.invalidDump("The dump has no schema version");
            }
            int cmp;
            try {
                cmp = SchemaVersions.compare(backupVersion, targetVersion);
            } catch (IllegalArgumentException ex) {
                throw BackupException.invalidDump("The dump has an invalid schema version");
            }
            if (cmp > 0) {
                throw new BackupException(BackupErrorCode.SCHEMA_TOO_NEW, "Backup of " + tables.service()
                        + " has schema version " + backupVersion + ", newer than this instance (" + targetVersion
                        + "). Upgrade the platform before restoring.");
            }
            if (cmp < 0) {
                warnings.add("Backup schema version " + backupVersion + " is older than " + targetVersion
                        + "; columns are mapped by name and new columns get their defaults");
            }
            warnings.addAll(hooks.validateMetadata(header.meta()));
            return backupVersion;
        }

        private TableLoad startTable(DumpReader.TableStart start) {
            currentTable = start.name();
            if (!tables.contains(start.name())) {
                warnings.add("Table " + start.name() + " is not restored by this version; ignored");
                return new TableLoad(start.name(), null, null, List.of());
            }
            if (!seen.add(start.name())) {
                throw BackupException.invalidDump("Table " + start.name() + " appears twice in the dump");
            }
            Map<String, BackupDatabase.Column> target = new HashMap<>();
            for (BackupDatabase.Column column : requireColumns(start.name())) {
                target.put(column.name(), column);
            }
            List<BackupDatabase.Column> insertColumns = new ArrayList<>();
            List<Integer> positions = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (int i = 0; i < start.columns().size(); i++) {
                BackupDatabase.Column column = target.get(start.columns().get(i));
                if (column == null) {
                    skipped.add(start.columns().get(i));
                } else {
                    insertColumns.add(column);
                    positions.add(i);
                }
            }
            if (insertColumns.isEmpty()) {
                throw BackupException.invalidDump("Table " + start.name() + " shares no column with this instance");
            }
            if (!skipped.isEmpty()) {
                warnings.add("Table " + start.name() + ": columns " + skipped + " no longer exist; ignored");
            }
            return new TableLoad(start.name(), insertColumns, positions.stream().mapToInt(Integer::intValue).toArray(),
                    List.copyOf(skipped));
        }

        private final class TableLoad {

            private final String table;
            private final List<BackupDatabase.Column> columns;
            private final int[] positions;
            private final List<String> skipped;
            private final List<String[]> batch = new ArrayList<>(BATCH_SIZE);
            private long rows;

            TableLoad(String table, List<BackupDatabase.Column> columns, int[] positions, List<String> skipped) {
                this.table = table;
                this.columns = columns;
                this.positions = positions;
                this.skipped = skipped;
            }

            void add(String[] values) {
                rows++;
                if (columns == null) {
                    return;
                }
                String[] projected = new String[positions.length];
                for (int i = 0; i < positions.length; i++) {
                    projected[i] = values[positions[i]];
                }
                batch.add(projected);
                if (batch.size() >= BATCH_SIZE) {
                    flush();
                }
            }

            long finish() {
                flush();
                if (columns == null) {
                    return 0;
                }
                reports.add(new ServiceImportReport.TableReport(table, rows, skipped));
                return rows;
            }

            private void flush() {
                if (columns != null && !batch.isEmpty()) {
                    database.insert(table, columns, batch);
                    batch.clear();
                }
            }
        }
    }
}
