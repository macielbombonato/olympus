package net.bombonato.olympus.sdk.tenant;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import net.bombonato.olympus.sdk.security.OlympusPrincipal;

/**
 * Tenant (and caller) of the current unit of work, held per thread.
 *
 * <p>For HTTP requests it is filled by {@link TenantContextFilter} from the validated token and cleared when the
 * request ends. Persistence reads it to scope every query and to stamp/verify {@code tenant_id}; without a tenant in
 * context no tenant-scoped row can be read or written. It is not inherited automatically by new threads: use
 * {@link #wrap(Runnable)}, {@link #propagatingExecutor(Executor)}, {@link TenantTaskDecorator}, or
 * {@link #callAs(UUID, Supplier)} / {@link #callAs(OlympusPrincipal, Supplier)}.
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

    public static Optional<Scope> currentScope() {
        return Optional.ofNullable(CURRENT.get());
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
        return callWithScope(new Scope(tenantId, null), work);
    }

    public static void runAs(UUID tenantId, Runnable work) {
        callAs(tenantId, () -> {
            work.run();
            return null;
        });
    }

    /** Runs work under a trusted {@link OlympusPrincipal} (preserving both tenant and caller identity). */
    public static <T> T callAs(OlympusPrincipal principal, Supplier<T> work) {
        Objects.requireNonNull(principal, "principal");
        if (principal.tenantId() == null) {
            throw new TenantMissingException();
        }
        return callWithScope(new Scope(principal.tenantId(), principal), work);
    }

    public static void runAs(OlympusPrincipal principal, Runnable work) {
        callAs(principal, () -> {
            work.run();
            return null;
        });
    }

    /**
     * Captures the current thread's {@link Scope} (if any) and propagates it while executing {@code task} on
     * another thread, restoring the worker thread's previous scope afterwards.
     */
    public static Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        Scope captured = CURRENT.get();
        return () -> callWithScope(captured, () -> {
            task.run();
            return null;
        });
    }

    /** Captures the current thread's {@link Scope} (if any) and propagates it to a {@link Supplier}. */
    public static <T> Supplier<T> wrapSupplier(Supplier<T> task) {
        Objects.requireNonNull(task, "task");
        Scope captured = CURRENT.get();
        return () -> callWithScope(captured, task);
    }

    /** Captures the current thread's {@link Scope} (if any) and propagates it to a {@link Callable}. */
    public static <T> Callable<T> wrapCallable(Callable<T> task) {
        Objects.requireNonNull(task, "task");
        Scope captured = CURRENT.get();
        return () -> {
            Scope previous = CURRENT.get();
            setScope(captured);
            try {
                return task.call();
            } finally {
                restore(previous);
            }
        };
    }

    /** Wraps an {@link Executor} so every submitted task inherits the caller's {@link TenantContext}. */
    public static Executor propagatingExecutor(Executor delegate) {
        Objects.requireNonNull(delegate, "delegate");
        return command -> delegate.execute(wrap(command));
    }

    static void open(OlympusPrincipal principal) {
        CURRENT.set(new Scope(principal.tenantId(), principal));
    }

    static void clear() {
        CURRENT.remove();
    }

    private static <T> T callWithScope(Scope scope, Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        Scope previous = CURRENT.get();
        setScope(scope);
        try {
            return work.get();
        } finally {
            restore(previous);
        }
    }

    private static void setScope(Scope scope) {
        if (scope == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(scope);
        }
    }

    private static void restore(Scope previous) {
        setScope(previous);
    }
}
