package net.bombonato.olympus.core.branding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.bombonato.olympus.common.audit.AuditEvent;
import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusProperties;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.TestPrincipals;

class BrandingServiceTest {

    private Store store;
    private RecordingAudit audit;
    private BrandingService service;
    private final OlympusPrincipal admin = TestPrincipals.of(UUID.randomUUID(), "default", false, "BRANDING_MANAGE");

    @BeforeEach
    void setUp() {
        store = new Store();
        audit = new RecordingAudit();
        OlympusProperties olympus = new OlympusProperties();
        olympus.setServiceName("core-service");
        service = new BrandingService(store.proxy(), audit, olympus);
    }

    @Test
    void getFallsBackToDefaultsWhenNothingIsStored() {
        assertEquals(new BrandingResponse("Olympus", "olympus"), service.get());
    }

    @Test
    void updatePersistsTrimmedNameAndPaletteAndAudits() {
        BrandingResponse updated = service.update(admin, new BrandingRequest("  Acme Portal  ", "forest"));

        assertEquals(new BrandingResponse("Acme Portal", "forest"), updated);
        assertEquals(1, store.saves);
        assertEquals("ada", store.row.getUpdatedBy());
        assertEquals(new BrandingResponse("Acme Portal", "forest"), service.get());
        assertEquals(1, audit.published);
    }

    @Test
    void updateRejectsInvalidInputWithoutSaving() {
        assertThrows(ApiException.class, () -> service.update(admin, new BrandingRequest("   ", "forest")));
        assertThrows(ApiException.class, () -> service.update(admin, new BrandingRequest("x".repeat(41), "forest")));
        assertThrows(ApiException.class, () -> service.update(admin, new BrandingRequest("Bad\nName", "forest")));
        assertThrows(ApiException.class, () -> service.update(admin, new BrandingRequest("Acme", "neon")));
        assertThrows(ApiException.class, () -> service.update(admin, new BrandingRequest("Acme", null)));
        assertEquals(0, store.saves);
        assertEquals(0, audit.published);
    }

    @Test
    void everyDeclaredPaletteIsAccepted() {
        for (String id : BrandingPalettes.IDS) {
            assertEquals(id, service.update(admin, new BrandingRequest("Acme", id)).paletteId());
        }
    }

    private static final class RecordingAudit implements AuditPublisher {
        private int published;

        @Override
        public void publish(AuditEvent event) {
            published++;
        }
    }

    private static final class Store {
        private int saves;
        private BrandingEntity row;

        private BrandingRepository proxy() {
            return (BrandingRepository) Proxy.newProxyInstance(
                    BrandingRepository.class.getClassLoader(),
                    new Class<?>[] {BrandingRepository.class},
                    (proxy, method, args) -> {
                        if ("findById".equals(method.getName())) {
                            return Optional.ofNullable(row);
                        }
                        if ("save".equals(method.getName()) && args != null && args[0] instanceof BrandingEntity entity) {
                            saves++;
                            row = entity;
                            return entity;
                        }
                        throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
