package net.bombonato.olympus.auth.backup;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

import net.bombonato.olympus.common.backup.BackupHooks;

/**
 * Keeps the invariant "the home tenant is one of the user's authorized tenants" after a restore. A backup from before
 * schema V4 has no {@code user_tenant} table, so that table is left empty by the engine; this adds the home tenant
 * of every user back (idempotent: rows that already exist are kept). Metadata hooks are delegated.
 */
public class UserTenantBackfillHooks implements BackupHooks {

    static final String BACKFILL = "INSERT INTO user_tenant (user_id, tenant_id) SELECT id, tenant_id FROM app_user"
            + " ON CONFLICT DO NOTHING";

    private final BackupHooks delegate;
    private final JdbcTemplate jdbc;

    public UserTenantBackfillHooks(BackupHooks delegate, JdbcTemplate jdbc) {
        this.delegate = delegate;
        this.jdbc = jdbc;
    }

    @Override
    public Map<String, String> exportMetadata() {
        return delegate.exportMetadata();
    }

    @Override
    public List<String> validateMetadata(Map<String, String> metadata) {
        return delegate.validateMetadata(metadata);
    }

    @Override
    public void afterRestore() {
        delegate.afterRestore();
        jdbc.update(BACKFILL);
    }
}
