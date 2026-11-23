package net.bombonato.olympus.common.backup;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;

/** In-memory {@link BackupDatabase} with transactional semantics (copy on begin, restore on rollback/failure). */
final class FakeBackupDatabase implements BackupDatabase {

    String version = "3";
    boolean failInsert;
    int snapshots;
    int insertCalls;
    final Map<String, List<Column>> schema = new LinkedHashMap<>();
    Map<String, List<String[]>> data = new LinkedHashMap<>();
    final List<String> log = new ArrayList<>();

    FakeBackupDatabase table(String name, String... columns) {
        schema.put(name, Arrays.stream(columns).map(c -> new Column(c, "text", false)).toList());
        data.put(name, new ArrayList<>());
        return this;
    }

    FakeBackupDatabase row(String table, String... values) {
        data.get(table).add(values);
        return this;
    }

    List<List<String>> rows(String table) {
        return data.get(table).stream().map(Arrays::asList).toList();
    }

    @Override
    public String schemaVersion() {
        return version;
    }

    @Override
    public List<Column> columns(String table) {
        return schema.getOrDefault(table, List.of());
    }

    @Override
    public void readRows(String table, List<Column> columns, Consumer<String[]> row) {
        List<String> names = schema.get(table).stream().map(Column::name).toList();
        for (String[] stored : data.get(table)) {
            String[] values = new String[columns.size()];
            for (int i = 0; i < columns.size(); i++) {
                values[i] = stored[names.indexOf(columns.get(i).name())];
            }
            row.accept(values);
        }
    }

    @Override
    public void deleteAll(String table) {
        log.add("delete " + table);
        data.get(table).clear();
    }

    @Override
    public void insert(String table, List<Column> columns, List<String[]> rows) {
        insertCalls++;
        if (failInsert) {
            throw new DataIntegrityViolationException("duplicate key value violates unique constraint\nDETAIL: x");
        }
        log.add("insert " + table + " " + rows.size());
        List<String> names = schema.get(table).stream().map(Column::name).toList();
        for (String[] values : rows) {
            String[] stored = new String[names.size()];
            for (int i = 0; i < columns.size(); i++) {
                stored[names.indexOf(columns.get(i).name())] = values[i];
            }
            data.get(table).add(stored);
        }
    }

    @Override
    public void resetSequences(String table, List<Column> columns) {
        log.add("reset " + table);
    }

    @Override
    public <T> T inSnapshot(Supplier<T> work) {
        snapshots++;
        return work.get();
    }

    @Override
    public <T> T inTransaction(boolean rollback, Supplier<T> work) {
        Map<String, List<String[]>> copy = copy(data);
        try {
            T result = work.get();
            if (rollback) {
                data = copy;
            }
            return result;
        } catch (RuntimeException ex) {
            data = copy;
            throw ex;
        }
    }

    private static Map<String, List<String[]>> copy(Map<String, List<String[]>> source) {
        Map<String, List<String[]>> copy = new LinkedHashMap<>();
        source.forEach((table, rows) -> copy.put(table, new ArrayList<>(rows)));
        return copy;
    }
}
