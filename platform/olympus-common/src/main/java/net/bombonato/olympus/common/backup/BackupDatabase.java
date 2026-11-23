package net.bombonato.olympus.common.backup;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Database operations used by {@link ServiceBackupEngine}. Values always travel as PostgreSQL text
 * representations (or {@code null}); column names and cast types come from the live catalog, never from a dump.
 */
public interface BackupDatabase {

    /** A column of an allowlisted table: its name, the base type used in {@code CAST(? AS type)}, identity flag. */
    record Column(String name, String castType, boolean identityAlways) {
    }

    /** Highest successfully applied Flyway version, or {@code null} when Flyway never ran. */
    String schemaVersion();

    /** Insertable columns in table order; empty when the table does not exist. */
    List<Column> columns(String table);

    /** Streams every row of the table (primary-key order) as text values aligned with {@code columns}. */
    void readRows(String table, List<Column> columns, Consumer<String[]> row);

    void deleteAll(String table);

    void insert(String table, List<Column> columns, List<String[]> rows);

    /** Moves serial / identity sequences past the highest value now stored. */
    void resetSequences(String table, List<Column> columns);

    /** Runs {@code work} in one read-only, repeatable-read transaction (consistent snapshot). */
    <T> T inSnapshot(Supplier<T> work);

    /** Runs {@code work} in one read-write transaction; {@code rollback} discards everything at the end (dry run). */
    <T> T inTransaction(boolean rollback, Supplier<T> work);
}
