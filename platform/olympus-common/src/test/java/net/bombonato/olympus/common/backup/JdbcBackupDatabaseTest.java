package net.bombonato.olympus.common.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

class JdbcBackupDatabaseTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final JdbcBackupDatabase db = new JdbcBackupDatabase(jdbc, transactions);
    private final List<BackupDatabase.Column> columns = List.of(
            new BackupDatabase.Column("id", "uuid", false), new BackupDatabase.Column("name", "text", false));

    @Test
    void schemaVersionIsTheHighestAppliedMigration() {
        when(jdbc.queryForList(JdbcBackupDatabase.SCHEMA_VERSIONS, String.class)).thenReturn(List.of("1", "10", "2"));
        assertThat(db.schemaVersion()).isEqualTo("10");
        verify(jdbc).setFetchSize(JdbcBackupDatabase.FETCH_SIZE);
    }

    @Test
    void schemaVersionIsNullWithoutFlywayHistory() {
        when(jdbc.queryForList(JdbcBackupDatabase.SCHEMA_VERSIONS, String.class))
                .thenThrow(new DataAccessResourceFailureException("no table"));
        assertThat(db.schemaVersion()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void columnsComeFromTheCatalog() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("id");
        when(rs.getString(2)).thenReturn("bigint");
        when(rs.getBoolean(3)).thenReturn(true);
        when(jdbc.query(eq(JdbcBackupDatabase.COLUMNS), any(RowMapper.class), eq("audit_event")))
                .thenAnswer(inv -> List.of(inv.<RowMapper<BackupDatabase.Column>>getArgument(1).mapRow(rs, 0)));

        assertThat(db.columns("audit_event")).containsExactly(new BackupDatabase.Column("id", "bigint", true));
    }

    @Test
    void readRowsCastsToTextAndOrdersByPrimaryKey() throws Exception {
        when(jdbc.queryForList(JdbcBackupDatabase.PRIMARY_KEY, String.class, "tenant")).thenReturn(List.of("id"));
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString(1)).thenReturn("1");
        when(rs.getString(2)).thenReturn(null);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        doAnswer(inv -> {
            inv.<RowCallbackHandler>getArgument(1).processRow(rs);
            return null;
        }).when(jdbc).query(sql.capture(), any(RowCallbackHandler.class));
        List<String[]> rows = new ArrayList<>();

        db.readRows("tenant", columns, rows::add);

        assertThat(sql.getValue()).isEqualTo("SELECT CAST(\"id\" AS text), CAST(\"name\" AS text) FROM \"tenant\""
                + " ORDER BY \"id\"");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsExactly("1", null);
    }

    @Test
    void readRowsWithoutPrimaryKeyHasNoOrderBy() {
        when(jdbc.queryForList(JdbcBackupDatabase.PRIMARY_KEY, String.class, "t")).thenReturn(List.of());
        db.readRows("t", columns, r -> { });
        verify(jdbc).query(eq("SELECT CAST(\"id\" AS text), CAST(\"name\" AS text) FROM \"t\""),
                any(RowCallbackHandler.class));
    }

    @Test
    void deleteAndParameterizedInsert() throws Exception {
        db.deleteAll("tenant");
        verify(jdbc).update("DELETE FROM \"tenant\"");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ParameterizedPreparedStatementSetter<String[]>> setter =
                ArgumentCaptor.forClass(ParameterizedPreparedStatementSetter.class);
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"1", "x'); DROP TABLE tenant; --"});
        db.insert("tenant", columns, rows);

        verify(jdbc).batchUpdate(eq("INSERT INTO \"tenant\" (\"id\", \"name\") VALUES (CAST(? AS uuid), CAST(? AS text))"),
                any(), eq(1), setter.capture());
        PreparedStatement ps = mock(PreparedStatement.class);
        setter.getValue().setValues(ps, rows.get(0));
        verify(ps).setString(1, "1");
        verify(ps).setString(2, "x'); DROP TABLE tenant; --");
    }

    @Test
    void identityColumnsOverrideSystemValues() {
        assertThat(JdbcBackupDatabase.insertSql("audit_event", List.of(new BackupDatabase.Column("id", "bigint", true))))
                .isEqualTo("INSERT INTO \"audit_event\" (\"id\") OVERRIDING SYSTEM VALUE VALUES (CAST(? AS bigint))");
        assertThat(JdbcBackupDatabase.quote("we\"ird")).isEqualTo("\"we\"\"ird\"");
    }

    @Test
    void sequencesMovePastTheRestoredValues() {
        when(jdbc.queryForObject(JdbcBackupDatabase.SERIAL_SEQUENCE, String.class, "\"audit_event\"", "id"))
                .thenReturn("public.audit_event_id_seq");
        when(jdbc.queryForObject(JdbcBackupDatabase.SERIAL_SEQUENCE, String.class, "\"audit_event\"", "name"))
                .thenReturn(null);

        db.resetSequences("audit_event", columns);

        verify(jdbc).queryForObject("SELECT setval(CAST(? AS regclass), COALESCE((SELECT MAX(\"id\") FROM "
                + "\"audit_event\"), 0) + 1, false)", Long.class, "public.audit_event_id_seq");
    }

    @Test
    void snapshotIsReadOnlyRepeatableRead() {
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        when(transactions.getTransaction(definition.capture())).thenReturn(new SimpleTransactionStatus());

        assertThat(db.inSnapshot(() -> "ok")).isEqualTo("ok");

        assertThat(definition.getValue().isReadOnly()).isTrue();
        assertThat(definition.getValue().getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThat(definition.getValue().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        JdbcBackupDatabase.SESSION_SETTINGS.forEach(s -> verify(jdbc).execute(s));
    }

    @Test
    void dryRunMarksTheTransactionRollbackOnly() {
        SimpleTransactionStatus dry = new SimpleTransactionStatus();
        SimpleTransactionStatus real = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(dry, real);

        assertThat(db.inTransaction(true, () -> 1)).isEqualTo(1);
        assertThat(db.inTransaction(false, () -> 2)).isEqualTo(2);

        assertThat(dry.isRollbackOnly()).isTrue();
        assertThat(real.isRollbackOnly()).isFalse();
        verify(transactions).commit(dry);
        verify(transactions).commit(real);
        verify(jdbc, times(2)).execute("SET LOCAL TimeZone = 'UTC'");
        verify(jdbc, times(2)).execute(JdbcBackupDatabase.CHECK_DEFERRED);
    }
}
