package net.bombonato.olympus.sdk.tenant;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import net.bombonato.olympus.sdk.security.OlympusPrincipal;

/**
 * Tenant (and caller) of the current unit of work, held per thread.
 *
 * <p>For HTTP requests it is filled by {@link TenantContextFilter} from the validated token and cleared when the
 * request ends. Persistence reads it to scope every query and to stamp/verify {@code tenant_id}; without a tenant in
 * context no tenant-scoped row can be read or written. It is not inherited by other threads: pass the tenant id to
 * async work explicitly and use {@link #callAs(UUID, Supplier)} there.
 */
public final class TenantContext {

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    /** What the current thread is allowed to see: exactly one tenant, and the caller when it is a user request. */
    public record Scope(UUID tenantId, OlympusPrincipal principal) {
        public Scope {
            Objects.requireNonNull(tenantId, "tenantId");
        }
    }

    public static Optional<UUID> currentTenantId() {
        Scope scope = CURRENT.get();
        return scope == null ? Optional.empty() : Optional.of(scope.tenantId());
    }

    public static UUID requireTenantId() {
        return currentTenantId().orElseThrow(TenantMissingException::new);
    }

    public static Optional<OlympusPrincipal> currentPrincipal() {
        Scope scope = CURRENT.get();
        return scope == null ? Optional.empty() : Optional.ofNullable(scope.principal());
    }

    /**
     * Runs work for ONE tenant outside an HTTP request (scheduled job, message consumer), restoring the previous
     * scope afterwards. It does not widen access: the work sees only {@code tenantId}'s rows, and there is no
     * "all tenants" mode. Only pass a tenant id you received from a trusted source for that tenant.
     */
    public static <T> T callAs(UUID tenantId, Supplier<T> work) {
        Scope previous = CURRENT.get();
        CURRENT.set(new Scope(tenantId, null));
        try {
            return work.get();
        } finally {
            restore(previous);
        }
    }

    public static void runAs(UUID tenantId, Runnable work) {
        callAs(tenantId, () -> {
            work.run();
            return null;
        });
    }

    static void open(OlympusPrincipal principal) {
        CURRENT.set(new Scope(principal.tenantId(), principal));
    }

    static void clear() {
        CURRENT.remove();
    }

    private static void restore(Scope previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }
}
