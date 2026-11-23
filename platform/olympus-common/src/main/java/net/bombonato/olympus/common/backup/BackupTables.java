package net.bombonato.olympus.common.backup;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Allowlist of the tables a service includes in the platform backup, ordered parents first (foreign keys).
 * Restore empties them in reverse order and reloads them in this order; tables not listed (sessions, signing keys,
 * Flyway history) are never read from or written by a backup.
 */
public record BackupTables(String service, List<String> tables) {

    private static final Pattern IDENTIFIER = Pattern.compile("^[a-z_][a-z0-9_]{0,62}$");

    public BackupTables {
        if (service == null || !IDENTIFIER.matcher(service).matches()) {
            throw new IllegalArgumentException("Invalid backup service name");
        }
        if (tables == null || tables.isEmpty()) {
            throw new IllegalArgumentException("At least one backup table is required");
        }
        for (String table : tables) {
            if (table == null || !IDENTIFIER.matcher(table).matches()) {
                throw new IllegalArgumentException("Invalid backup table name: " + table);
            }
        }
        if (tables.stream().distinct().count() != tables.size()) {
            throw new IllegalArgumentException("Duplicate backup table");
        }
        tables = List.copyOf(tables);
    }

    public static BackupTables of(String service, String... tables) {
        return new BackupTables(service, List.of(tables));
    }

    public boolean contains(String table) {
        return tables.contains(table);
    }
}
