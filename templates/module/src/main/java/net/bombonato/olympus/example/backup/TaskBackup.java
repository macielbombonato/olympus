package net.bombonato.olympus.example.backup;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.web.ApiProblem;

/**
 * Exports / imports the module's own data for the platform backup, as NDJSON: one header line, then one line per
 * task. Reads and writes through JDBC (no Hibernate tenant filter): the backup covers ALL tenants and every row keeps
 * its original {@code tenant_id}. Add every new business table here, parents before children.
 */
@Component
public class TaskBackup {

    static final String HEADER = "header";
    private static final int BATCH = 500;
    private static final String COLUMNS =
            "id, tenant_id, title, done, created_at, created_by, created_by_name, updated_at, updated_by";

    public record Header(String type, String module, String schemaVersion) {
    }

    public record TaskRow(UUID id, UUID tenantId, String title, boolean done, OffsetDateTime createdAt,
            UUID createdBy, String createdByName, OffsetDateTime updatedAt, UUID updatedBy) {
    }

    /** Returned to core-service, shown in the restore report. */
    public record ImportReport(int rows, boolean dryRun, List<String> warnings) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Flyway flyway;
    private final ModuleManifest manifest;

    public TaskBackup(JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper json, Flyway flyway,
            ModuleManifest manifest) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.flyway = flyway;
        this.manifest = manifest;
    }

    public void export(OutputStream out) throws IOException {
        Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        writeLine(writer, new Header(HEADER, manifest.key(), schemaVersion()));
        RowCallbackHandler writeRow = rs -> writeLine(writer, new TaskRow(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("title"),
                rs.getBoolean("done"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("created_by", UUID.class),
                rs.getString("created_by_name"),
                rs.getObject("updated_at", OffsetDateTime.class),
                rs.getObject("updated_by", UUID.class)));
        try {
            tx.executeWithoutResult(status -> jdbc.query("select " + COLUMNS + " from task order by id", writeRow));
        } catch (UncheckedIOException ex) {
            throw ex.getCause();
        }
        writer.flush();
    }

    /** Replaces every task with the dump in ONE transaction; {@code dryRun} runs the same load and rolls it back. */
    public ImportReport importDump(InputStream in, boolean dryRun) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        Header header = parse(reader.readLine(), Header.class);
        if (header == null || !HEADER.equals(header.type()) || !manifest.key().equals(header.module())) {
            throw unprocessable("Not a backup of module " + manifest.key());
        }
        String current = schemaVersion();
        if (isNewer(header.schemaVersion(), current)) {
            throw unprocessable("Backup schema " + header.schemaVersion() + " is newer than " + current);
        }
        try {
            return tx.execute(status -> {
                jdbc.update("delete from task");
                int rows = load(reader);
                if (dryRun) {
                    status.setRollbackOnly();
                }
                return new ImportReport(rows, dryRun, List.of());
            });
        } catch (UncheckedIOException ex) {
            throw ex.getCause();
        }
    }

    private int load(BufferedReader reader) {
        List<Object[]> batch = new ArrayList<>(BATCH);
        int rows = 0;
        try {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (line.isBlank()) {
                    continue;
                }
                TaskRow row = parse(line, TaskRow.class);
                if (row == null || row.id() == null || row.tenantId() == null) {
                    throw unprocessable("Invalid task row " + (rows + 1));
                }
                batch.add(new Object[] {row.id(), row.tenantId(), row.title(), row.done(), row.createdAt(),
                        row.createdBy(), row.createdByName(), row.updatedAt(), row.updatedBy()});
                rows++;
                if (batch.size() == BATCH) {
                    insert(batch);
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        insert(batch);
        return rows;
    }

    private void insert(List<Object[]> batch) {
        if (!batch.isEmpty()) {
            jdbc.batchUpdate("insert into task (" + COLUMNS + ") values (?, ?, ?, ?, ?, ?, ?, ?, ?)", batch);
            batch.clear();
        }
    }

    private <T> T parse(String line, Class<T> type) {
        if (line == null) {
            return null;
        }
        try {
            return json.readValue(line, type);
        } catch (JsonProcessingException ex) {
            // Never echo row content: the message only says where the dump broke.
            throw unprocessable("Malformed backup line for " + type.getSimpleName());
        }
    }

    private void writeLine(Writer writer, Object value) {
        try {
            writer.write(json.writeValueAsString(value));
            writer.write('\n');
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    String schemaVersion() {
        MigrationInfo info = flyway.info().current();
        return info == null || info.getVersion() == null ? "0" : info.getVersion().getVersion();
    }

    static boolean isNewer(String backupVersion, String currentVersion) {
        if (backupVersion == null || backupVersion.isBlank()) {
            return false;
        }
        try {
            return MigrationVersion.fromVersion(backupVersion).isNewerThan(currentVersion);
        } catch (RuntimeException ex) {
            throw unprocessable("Invalid backup schema version");
        }
    }

    private static ApiProblem unprocessable(String reason) {
        return new ApiProblem(HttpStatus.UNPROCESSABLE_ENTITY, reason);
    }
}
