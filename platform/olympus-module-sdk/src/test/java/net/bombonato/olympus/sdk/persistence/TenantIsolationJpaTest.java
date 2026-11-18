package net.bombonato.olympus.sdk.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import net.bombonato.olympus.sdk.tenant.CrossTenantAccessException;
import net.bombonato.olympus.sdk.tenant.TenantContext;
import net.bombonato.olympus.sdk.tenant.TenantMissingException;
import net.bombonato.olympus.sdk.testapp.Note;
import net.bombonato.olympus.sdk.testapp.NoteRepository;
import net.bombonato.olympus.sdk.testapp.TestModuleApplication;

/** Tenant B must not read, update or delete tenant A's rows — not by query, not by id, not in bulk. */
@SpringBootTest(classes = TestModuleApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
class TenantIsolationJpaTest {

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");

    @Autowired
    private NoteRepository notes;

    @Autowired
    private EntityManager em;

    @Autowired
    private TransactionTemplate tx;

    private UUID noteOfA;

    @BeforeEach
    void seed() {
        run(TENANT_A, notes::deleteEverything);
        run(TENANT_B, notes::deleteEverything);
        noteOfA = as(TENANT_A, () -> notes.save(new Note("secret of A")).getId());
        run(TENANT_B, () -> notes.save(new Note("note of B")));
    }

    @Test
    void insertStampsTheCurrentTenant() {
        Note stored = as(TENANT_A, () -> notes.findById(noteOfA).orElseThrow());
        assertThat(stored.getTenantId()).isEqualTo(TENANT_A);
        assertThat(stored.getCreatedAt()).isNotNull();
        assertThat(stored.getUpdatedAt()).isNotNull();
    }

    @Test
    void tenantBCannotReadTenantARowsEvenById() {
        assertThat(as(TENANT_B, () -> notes.findById(noteOfA))).isEmpty();
        assertThat(as(TENANT_B, () -> notes.existsById(noteOfA))).isFalse();
        assertThat(as(TENANT_B, () -> notes.findAllById(List.of(noteOfA)))).isEmpty();
        assertThat(as(TENANT_B, () -> em.find(Note.class, noteOfA))).isNull();
        assertThat(as(TENANT_B, () -> notes.findAll())).extracting(Note::getTitle).containsExactly("note of B");
        assertThat(as(TENANT_B, () -> notes.count())).isEqualTo(1);
        assertThat(as(TENANT_A, () -> notes.findAll())).extracting(Note::getTitle).containsExactly("secret of A");
    }

    @Test
    void tenantBCannotUpdateTenantARowById() {
        assertThatThrownBy(() -> as(TENANT_B, () -> notes.save(Note.detached(noteOfA, "hacked"))))
                .isInstanceOf(RuntimeException.class);

        Note forged = Note.detached(noteOfA, "hacked again");
        forged.setTenantId(TENANT_A);
        assertThatThrownBy(() -> as(TENANT_B, () -> notes.save(forged))).isInstanceOf(RuntimeException.class);

        assertThat(as(TENANT_B, () -> notes.renameAll("bulk hacked"))).isEqualTo(1);
        assertThat(as(TENANT_A, () -> notes.findById(noteOfA).orElseThrow().getTitle())).isEqualTo("secret of A");
    }

    @Test
    void tenantBCannotDeleteTenantARows() {
        run(TENANT_B, () -> notes.deleteById(noteOfA));
        run(TENANT_B, () -> notes.deleteAllById(List.of(noteOfA)));
        assertThat(as(TENANT_B, () -> notes.deleteEverything())).isEqualTo(1);

        assertThat(as(TENANT_A, () -> notes.existsById(noteOfA))).isTrue();
        assertThat(as(TENANT_B, () -> notes.count())).isZero();
    }

    @Test
    void cannotInsertARowForAnotherTenant() {
        Note forged = new Note("planted in A");
        forged.setTenantId(TENANT_A);
        assertThatThrownBy(() -> as(TENANT_B, () -> notes.save(forged)))
                .satisfies(ex -> assertCausedBy(ex, CrossTenantAccessException.class));
        assertThat(as(TENANT_A, () -> notes.count())).isEqualTo(1);
    }

    @Test
    void nativeQueriesCannotSmuggleRowsOfAnotherTenant() {
        assertThatThrownBy(() -> as(TENANT_B, () -> em.createNativeQuery("select * from note", Note.class).getResultList()))
                .satisfies(ex -> assertCausedBy(ex, CrossTenantAccessException.class));
    }

    @Test
    void withoutTenantNothingIsVisibleOrWritable() {
        List<Note> all = tx.execute(status -> notes.findAll());
        assertThat(all).isEmpty();
        Optional<Note> byId = tx.execute(status -> notes.findById(noteOfA));
        assertThat(byId).isEmpty();
        assertThatThrownBy(() -> tx.execute(status -> notes.save(new Note("orphan"))))
                .satisfies(ex -> assertCausedBy(ex, TenantMissingException.class));
    }

    private <T> T as(UUID tenant, Supplier<T> work) {
        return TenantContext.callAs(tenant, () -> tx.execute(status -> work.get()));
    }

    private void run(UUID tenant, Runnable work) {
        as(tenant, () -> {
            work.run();
            return null;
        });
    }

    static void assertCausedBy(Throwable error, Class<? extends Throwable> expected) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (expected.isInstance(cause)) {
                return;
            }
        }
        throw new AssertionError("Expected " + expected.getSimpleName() + " in the cause chain of " + error, error);
    }
}
