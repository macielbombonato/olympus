package net.bombonato.olympus.sdk.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.bombonato.olympus.sdk.tenant.CrossTenantAccessException;
import net.bombonato.olympus.sdk.tenant.TenantContext;
import net.bombonato.olympus.sdk.tenant.TenantMissingException;

class TenantScopeListenerTest {

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();

    private final TenantScopeListener listener = new TenantScopeListener();

    static class Row extends TenantScopedEntity {
    }

    /** Owned but not a TenantScopedEntity (e.g. a custom base class): verified, never stamped. */
    static class Owned implements TenantOwned {
        private UUID tenantId;

        @Override
        public UUID getTenantId() {
            return tenantId;
        }

        @Override
        public void setTenantId(UUID tenantId) {
            this.tenantId = tenantId;
        }
    }

    @Test
    void insertStampsTenantAndAuditColumnsForBackgroundWork() {
        Row row = new Row();
        TenantContext.runAs(A, () -> listener.beforeInsert(row));

        assertThat(row.getTenantId()).isEqualTo(A);
        assertThat(row.getCreatedAt()).isNotNull();
        assertThat(row.getUpdatedAt()).isEqualTo(row.getCreatedAt());
        assertThat(row.getCreatedBy()).isNull();
        assertThat(row.getCreatedByName()).isNull();
        assertThat(row.getUpdatedBy()).isNull();
    }

    @Test
    void insertRefusesARowAlreadyStampedForAnotherTenant() {
        Row row = new Row();
        row.setTenantId(B);
        assertThatThrownBy(() -> TenantContext.runAs(A, () -> listener.beforeInsert(row)))
                .isInstanceOf(CrossTenantAccessException.class)
                .hasMessageContaining("Row");
    }

    @Test
    void insertWithoutTenantFails() {
        assertThatThrownBy(() -> listener.beforeInsert(new Row())).isInstanceOf(TenantMissingException.class);
    }

    @Test
    void sameTenantMayUpdateLoadAndDelete() {
        Row row = new Row();
        row.setTenantId(A);
        TenantContext.runAs(A, () -> {
            listener.afterLoad(row);
            listener.beforeUpdate(row);
            listener.beforeDelete(row);
        });
        assertThat(row.getUpdatedAt()).isNotNull();
    }

    @Test
    void otherTenantCannotLoadUpdateOrDelete() {
        Row row = new Row();
        row.setTenantId(B);
        assertThatThrownBy(() -> TenantContext.runAs(A, () -> listener.afterLoad(row)))
                .isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> TenantContext.runAs(A, () -> listener.beforeUpdate(row)))
                .isInstanceOf(CrossTenantAccessException.class);
        assertThatThrownBy(() -> TenantContext.runAs(A, () -> listener.beforeDelete(row)))
                .isInstanceOf(CrossTenantAccessException.class);
    }

    @Test
    void plainTenantOwnedRowsAreStampedAndVerifiedWithoutAuditColumns() {
        Owned owned = new Owned();
        TenantContext.runAs(A, () -> {
            listener.beforeInsert(owned);
            listener.beforeUpdate(owned);
        });
        assertThat(owned.getTenantId()).isEqualTo(A);
    }

    @Test
    void resolverNeverReturnsRootAndFallsBackToNoTenant() {
        OlympusTenantIdentifierResolver resolver = new OlympusTenantIdentifierResolver();
        assertThat(resolver.resolveCurrentTenantIdentifier()).isEqualTo(OlympusTenantIdentifierResolver.NO_TENANT);
        assertThat(TenantContext.callAs(A, resolver::resolveCurrentTenantIdentifier)).isEqualTo(A);
        assertThat(resolver.isRoot(A)).isFalse();
        assertThat(resolver.validateExistingCurrentSessions()).isFalse();
    }
}
