package net.bombonato.olympus.common.backup;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PostgreSQL implementation of {@link BackupDatabase}. Every value is read as {@code CAST(col AS text)} and written
 * back with {@code CAST(? AS <type>)}, where the type is the column's base type from {@code pg_catalog} (no length
 * modifier, so an over-long value fails instead of being truncated). Identifiers come from the allowlist and the
 * catalog and are always double-quoted; no SQL text is ever taken from a dump.
 */
public class JdbcBackupDatabase implements BackupDatabase {

    static final int FETCH_SIZE = 500;

    static final String SCHEMA_VERSIONS =
            "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL";

    static final String COLUMNS = """
            SELECT a.attname, format_type(a.atttypid, NULL), a.attidentity = 'a'
            FROM pg_attribute a
            JOIN pg_class c ON c.oid = a.attrelid
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = current_schema() AND c.relname = ? AND c.relkind = 'r'
              AND a.attnum > 0 AND NOT a.attisdropped AND a.attgenerated = ''
            ORDER BY a.attnum""";

    static final String PRIMARY_KEY = """
            SELECT a.attname
            FROM pg_index i
            JOIN pg_class c ON c.oid = i.indrelid
            JOIN pg_namespace n ON n.oid = c.relnamespace
            JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey)
            WHERE i.indisprimary AND n.nspname = current_schema() AND c.relname = ?
            ORDER BY a.attnum""";

    static final String SERIAL_SEQUENCE = "SELECT pg_get_serial_sequence(?, ?)";

    static final List<String> SESSION_SETTINGS = List.of(
            "SET LOCAL TimeZone = 'UTC'",
            "SET LOCAL DateStyle = 'ISO, MDY'",
            "SET LOCAL IntervalStyle = 'postgres'",
            "SET LOCAL extra_float_digits = 3");

    /**
     * Deferred foreign keys (e.g. a self-reference restored in primary-key order) are checked before a write
     * transaction ends, so a dry run that rolls back still reports a dangling reference.
     */
    static final String CHECK_DEFERRED = "SET CONSTRAINTS ALL IMMEDIATE";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final TransactionTemplate readWrite;

    public JdbcBackupDatabase(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.jdbc.setFetchSize(FETCH_SIZE);
        this.snapshot = new TransactionTemplate(transactions);
        this.snapshot.setReadOnly(true);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readWrite = new TransactionTemplate(transactions);
        this.readWrite.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public String schemaVersion() {
        try {
            return SchemaVersions.max(jdbc.queryForList(SCHEMA_VERSIONS, String.class));
        } catch (DataAccessException ex) {
            return null;
        }
    }

    @Override
    public List<Column> columns(String table) {
        return jdbc.query(COLUMNS, (rs, i) -> new Column(rs.getString(1), rs.getString(2), rs.getBoolean(3)), table);
    }

    @Override
    public void readRows(String table, List<Column> columns, Consumer<String[]> row) {
        StringJoiner select = new StringJoiner(", ", "SELECT ", " FROM " + quote(table));
        for (Column column : columns) {
            select.add("CAST(" + quote(column.name()) + " AS text)");
        }
        List<String> key = jdbc.queryForList(PRIMARY_KEY, String.class, table);
        StringBuilder sql = new StringBuilder(select.toString());
        if (!key.isEmpty()) {
            StringJoiner order = new StringJoiner(", ", " ORDER BY ", "");
            key.forEach(k -> order.add(quote(k)));
            sql.append(order);
        }
        int width = columns.size();
        jdbc.query(sql.toString(), rs -> {
            String[] values = new String[width];
            for (int i = 0; i < width; i++) {
                values[i] = rs.getString(i + 1);
            }
            row.accept(values);
        });
    }

    @Override
    public void deleteAll(String table) {
        jdbc.update("DELETE FROM " + quote(table));
    }

    @Override
    public void insert(String table, List<Column> columns, List<String[]> rows) {
        jdbc.batchUpdate(insertSql(table, columns), new ArrayList<>(rows), rows.size(), (ps, values) -> {
            for (int i = 0; i < values.length; i++) {
                ps.setString(i + 1, values[i]);
            }
        });
    }

    static String insertSql(String table, List<Column> columns) {
        StringJoiner names = new StringJoiner(", ", "(", ")");
        StringJoiner params = new StringJoiner(", ", "(", ")");
        boolean identity = false;
        for (Column column : columns) {
            names.add(quote(column.name()));
            params.add("CAST(? AS " + column.castType() + ")");
            identity |= column.identityAlways();
        }
        return "INSERT INTO " + quote(table) + " " + names + (identity ? " OVERRIDING SYSTEM VALUE" : "")
                + " VALUES " + params;
    }

    @Override
    public void resetSequences(String table, List<Column> columns) {
        for (Column column : columns) {
            String sequence = jdbc.queryForObject(SERIAL_SEQUENCE, String.class, quote(table), column.name());
            if (sequence != null) {
                jdbc.queryForObject("SELECT setval(CAST(? AS regclass), COALESCE((SELECT MAX(" + quote(column.name())
                        + ") FROM " + quote(table) + "), 0) + 1, false)", Long.class, sequence);
            }
        }
    }

    @Override
    public <T> T inSnapshot(Supplier<T> work) {
        return snapshot.execute(status -> {
            applySessionSettings();
            return work.get();
        });
    }

    @Override
    public <T> T inTransaction(boolean rollback, Supplier<T> work) {
        return readWrite.execute(status -> {
            applySessionSettings();
            T result = work.get();
            jdbc.execute(CHECK_DEFERRED);
            if (rollback) {
                status.setRollbackOnly();
            }
            return result;
        });
    }

    private void applySessionSettings() {
        SESSION_SETTINGS.forEach(jdbc::execute);
    }

    static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
