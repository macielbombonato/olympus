package net.bombonato.olympus.sdk.persistence;

import java.util.List;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;

/** Fails startup when a JPA entity is not a {@link TenantScopedEntity}: module data is always tenant-scoped. */
public class TenantScopeVerifier implements SmartInitializingSingleton {

    private final ObjectProvider<EntityManagerFactory> factories;

    public TenantScopeVerifier(ObjectProvider<EntityManagerFactory> factories) {
        this.factories = factories;
    }

    @Override
    public void afterSingletonsInstantiated() {
        factories.orderedStream().forEach(factory -> {
            List<String> unscoped = factory.getMetamodel().getEntities().stream()
                    .map(EntityType::getJavaType)
                    .filter(type -> !TenantScopedEntity.class.isAssignableFrom(type))
                    .map(Class::getName)
                    .sorted()
                    .toList();
            if (!unscoped.isEmpty()) {
                throw new IllegalStateException("Every Olympus module entity must extend "
                        + TenantScopedEntity.class.getName() + " (tenant isolation). Not tenant-scoped: " + unscoped);
            }
        });
    }
}
