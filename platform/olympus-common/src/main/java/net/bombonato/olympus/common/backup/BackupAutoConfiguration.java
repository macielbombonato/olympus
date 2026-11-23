package net.bombonato.olympus.common.backup;

import java.time.Clock;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Enables {@code /internal/backup/**} in any servlet service that declares a {@link BackupTables} bean.
 * The engine gets its own {@link JdbcTemplate} (streaming fetch size) on the service's DataSource and runs in the
 * service's transaction manager.
 */
@AutoConfiguration(afterName = {
    "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
    "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration",
    "org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration"})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(JdbcTemplate.class)
@ConditionalOnBean({BackupTables.class, DataSource.class, PlatformTransactionManager.class})
public class BackupAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public BackupDatabase backupDatabase(DataSource dataSource, PlatformTransactionManager transactions) {
        return new JdbcBackupDatabase(new JdbcTemplate(dataSource), transactions);
    }

    @Bean
    @ConditionalOnMissingBean
    public ServiceBackupEngine serviceBackupEngine(BackupTables tables, BackupDatabase database,
            ObjectProvider<BackupHooks> hooks) {
        return new ServiceBackupEngine(tables, database, hooks.getIfAvailable(), new ObjectMapper(), Clock.systemUTC(),
                DumpReader.DEFAULT_MAX_LINE_BYTES);
    }

    @Bean
    @ConditionalOnMissingBean
    public InternalBackupController internalBackupController(ServiceBackupEngine engine) {
        return new InternalBackupController(engine);
    }
}
