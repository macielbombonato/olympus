package net.bombonato.olympus.sdk.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;

/**
 * Fails startup when the module's datasource points at a platform database ({@code olympus_*}). Every module owns
 * its database; platform databases belong to the platform services only.
 */
public class PlatformDatabaseGuard implements SmartInitializingSingleton {

    static final String PLATFORM_PREFIX = "olympus_";

    private final ObjectProvider<DataSource> dataSources;

    public PlatformDatabaseGuard(ObjectProvider<DataSource> dataSources) {
        this.dataSources = dataSources;
    }

    @Override
    public void afterSingletonsInstantiated() {
        dataSources.orderedStream().forEach(dataSource -> {
            String catalog;
            try (Connection connection = dataSource.getConnection()) {
                catalog = connection.getCatalog();
            } catch (SQLException ex) {
                throw new IllegalStateException("Cannot connect to the module database: " + ex.getMessage(), ex);
            }
            check(catalog);
        });
    }

    static void check(String catalog) {
        if (catalog != null && catalog.toLowerCase(Locale.ROOT).startsWith(PLATFORM_PREFIX)) {
            throw new IllegalStateException("Module datasource points at platform database '" + catalog
                    + "'. A module must use its own database (own container in its own compose), never olympus_*.");
        }
    }
}
