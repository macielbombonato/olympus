package net.bombonato.olympus.core.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import net.bombonato.olympus.common.web.PageResponse;
import net.bombonato.olympus.core.TestPrincipals;

class AuditStoreTest {

    @Test
    void searchForcesTheCallerTenantAndSkipsImpossibleFilters() {
        RecordingRepository repository = new RecordingRepository();
        AuditStore store = new AuditStore(repository.proxy());
        var user = TestPrincipals.of(UUID.randomUUID(), "default", false);

        PageResponse<?> empty = store.search(user, 0, 20, null, null, null, "acme");
        assertEquals(0, empty.totalElements());
        assertEquals(0, repository.searches);

        store.search(user, 0, 500, "Ada", "file", "CREATE", null);
        assertEquals(1, repository.searches);
        assertEquals("Ada", repository.q);
        assertEquals("file", repository.entity);
        assertEquals("CREATE", repository.action);
        assertEquals("default", repository.tenant);
        assertEquals(100, repository.pageable.getPageSize());
        Sort.Order order = repository.pageable.getSort().getOrderFor("occurredAt");
        assertEquals(Sort.Direction.DESC, order.getDirection());
    }

    private static final class RecordingRepository {
        private int searches;
        private String q;
        private String entity;
        private String action;
        private String tenant;
        private Pageable pageable;

        private AuditEventRepository proxy() {
            return (AuditEventRepository) Proxy.newProxyInstance(
                    AuditEventRepository.class.getClassLoader(),
                    new Class<?>[] {AuditEventRepository.class},
                    (proxy, method, args) -> {
                        if ("search".equals(method.getName())) {
                            searches++;
                            q = (String) args[0];
                            entity = (String) args[1];
                            action = (String) args[2];
                            tenant = (String) args[3];
                            pageable = (Pageable) args[4];
                            return new PageImpl<>(List.of());
                        }
                        if (method.getReturnType().equals(boolean.class)) {
                            return false;
                        }
                        if (method.getReturnType().equals(int.class)) {
                            return 0;
                        }
                        if (method.getReturnType().equals(long.class)) {
                            return 0L;
                        }
                        if (method.getReturnType().equals(List.class)) {
                            return List.of();
                        }
                        if (method.getReturnType().equals(Optional.class)) {
                            return Optional.empty();
                        }
                        return null;
                    });
        }
    }
}
