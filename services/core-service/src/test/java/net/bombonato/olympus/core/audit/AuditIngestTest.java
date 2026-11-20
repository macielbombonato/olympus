package net.bombonato.olympus.core.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import net.bombonato.olympus.common.audit.AuditEvent;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.ApiException;
import net.bombonato.olympus.core.Strings;
import net.bombonato.olympus.core.TestPrincipals;

class AuditIngestTest {

    private final AuditEventRepository repository = mock(AuditEventRepository.class);
    private final AuditStore store = new AuditStore(repository);

    @Test
    void saveTrimsAndDefaultsTheTimestamp() {
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        AuditEventView v = store.save(new AuditEvent(" auth ", " user ", "1", " CREATE ", "acme", "u1", "ada",
                "{}", null));

        assertThat(v.service()).isEqualTo("auth");
        assertThat(v.entity()).isEqualTo("user");
        assertThat(v.action()).isEqualTo("CREATE");
        assertThat(v.occurredAt()).isNotNull();
        assertThat(v.tenantKey()).isEqualTo("acme");
        assertThat(v.actorUsername()).isEqualTo("ada");

        Instant at = Instant.parse("2026-01-01T00:00:00Z");
        new DbAuditPublisher(store).publish(new AuditEvent("s", "e", null, "a", null, null, null, null, at));
        assertThat(store.save(new AuditEvent("s", "e", null, "a", null, null, null, null, at)).occurredAt())
                .isEqualTo(at);
    }

    @Test
    void saveRejectsIncompleteEvents() {
        assertThatThrownBy(() -> store.save(null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> store.save(new AuditEvent(" ", "e", null, "a", null, null, null, null, null)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> store.save(new AuditEvent("s", null, null, "a", null, null, null, null, null)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> store.save(new AuditEvent("s", "e", null, "", null, null, null, null, null)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void searchClampsPagingAndEscapesTheTerm() {
        AuditEventEntity row = new AuditEventEntity();
        row.setService("auth");
        when(repository.search(eq("50\\%\\_off\\\\"), anyString(), anyString(), anyString(), any()))
                .thenReturn(new PageImpl<>(List.of(row)));
        OlympusPrincipal root = TestPrincipals.of(UUID.randomUUID(), "acme", true);

        var page = store.search(root, -3, 0, " 50%_off\\ ", " ", null, "other");

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).search(anyString(), anyString(), anyString(), eq("other"), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isZero();
        assertThat(pageable.getValue().getPageSize()).isEqualTo(AuditStore.DEFAULT_PAGE_SIZE);
        assertThat(page.content()).extracting(AuditEventView::service).containsExactly("auth");
        assertThat(Strings.emptyIfBlank(null)).isEmpty();
        assertThat(Strings.likeTerm(null)).isEmpty();
    }

    @Test
    void principalWithoutTenantSeesNoForeignTenant() {
        OlympusPrincipal noTenant = new OlympusPrincipal(UUID.randomUUID(), "x", null, null, null, null, false,
                java.util.Set.of(), List.of(), null);
        assertThat(AuditVisibility.of(noTenant, null).tenantFilter()).isEmpty();
    }
}
