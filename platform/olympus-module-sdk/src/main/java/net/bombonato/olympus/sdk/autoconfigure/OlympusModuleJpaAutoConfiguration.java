package net.bombonato.olympus.sdk.autoconfigure;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.cfg.AvailableSettings;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;

import net.bombonato.olympus.sdk.persistence.OlympusTenantIdentifierResolver;
import net.bombonato.olympus.sdk.persistence.PlatformDatabaseGuard;
import net.bombonato.olympus.sdk.persistence.TenantScopeVerifier;

/**
 * Wires Hibernate's {@code @TenantId} discriminator to the tenant context, verifies every entity is tenant-scoped
 * and refuses platform databases.
 */
@AutoConfiguration(before = HibernateJpaAutoConfiguration.class)
@ConditionalOnClass({EntityManagerFactory.class, AvailableSettings.class})
public class OlympusModuleJpaAutoConfiguration {

    @Bean
    public HibernatePropertiesCustomizer olympusTenantResolverCustomizer() {
        OlympusTenantIdentifierResolver resolver = new OlympusTenantIdentifierResolver();
        return properties -> properties.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, resolver);
    }

    @Bean
    public TenantScopeVerifier olympusTenantScopeVerifier(ObjectProvider<EntityManagerFactory> factories) {
        return new TenantScopeVerifier(factories);
    }

    @Bean
    public PlatformDatabaseGuard olympusPlatformDatabaseGuard(ObjectProvider<DataSource> dataSources) {
        return new PlatformDatabaseGuard(dataSources);
    }
}
