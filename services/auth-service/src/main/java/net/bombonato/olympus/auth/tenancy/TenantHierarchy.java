package net.bombonato.olympus.auth.tenancy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;

/**
 * In-memory view of the master → child tenant tree, built from every tenant row.
 * <ul>
 * <li>A tenant is <b>effectively active</b> when it and every ancestor are {@code ACTIVE}: locking a master blocks
 * all its descendants without touching their own status, so unlocking the master restores them.</li>
 * <li>Depth is unlimited. Cycles are rejected on write ({@link #wouldCreateCycle}); a cycle that still reaches the
 * data (e.g. a hand-edited database) is treated as blocked, never as an infinite loop.</li>
 * <li>Siblings are ordered by name (case-insensitive), then key, so every listing is deterministic.</li>
 * </ul>
 */
public final class TenantHierarchy {

    public static final Comparator<Tenant> BY_NAME = Comparator
            .comparing((Tenant t) -> t.getName() == null ? "" : t.getName().toLowerCase(Locale.ROOT))
            .thenComparing(t -> t.getKey() == null ? "" : t.getKey());

    /** A tenant and its distance from the top of the tree (0 = no master). */
    public record Node(Tenant tenant, int depth) {
    }

    private final Map<UUID, Tenant> byId = new HashMap<>();
    private final Map<UUID, List<Tenant>> children = new HashMap<>();

    private TenantHierarchy(Collection<Tenant> tenants) {
        for (Tenant tenant : tenants) {
            if (tenant != null && tenant.getId() != null) {
                byId.put(tenant.getId(), tenant);
            }
        }
        for (Tenant tenant : byId.values()) {
            UUID parent = tenant.getParentTenantId();
            if (parent != null && byId.containsKey(parent)) {
                children.computeIfAbsent(parent, k -> new ArrayList<>()).add(tenant);
            }
        }
        children.values().forEach(list -> list.sort(BY_NAME));
    }

    public static TenantHierarchy of(Collection<Tenant> tenants) {
        return new TenantHierarchy(tenants == null ? List.of() : tenants);
    }

    public Optional<Tenant> find(UUID id) {
        return Optional.ofNullable(id == null ? null : byId.get(id));
    }

    /** Masters of {@code id}, nearest first. Stops at a missing master or at a cycle. */
    public List<Tenant> ancestors(UUID id) {
        List<Tenant> result = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        Tenant current = byId.get(id);
        if (current == null) {
            return result;
        }
        seen.add(current.getId());
        UUID parentId = current.getParentTenantId();
        while (parentId != null && byId.containsKey(parentId) && seen.add(parentId)) {
            Tenant parent = byId.get(parentId);
            result.add(parent);
            parentId = parent.getParentTenantId();
        }
        return result;
    }

    /** Whether the master chain of {@code id} loops (only possible with hand-edited data). */
    public boolean reachesCycle(UUID id) {
        Set<UUID> seen = new HashSet<>();
        Tenant current = byId.get(id);
        while (current != null) {
            if (!seen.add(current.getId())) {
                return true;
            }
            UUID parentId = current.getParentTenantId();
            current = parentId == null ? null : byId.get(parentId);
        }
        return false;
    }

    /** The tenant and all its masters are ACTIVE (unknown tenants and looping chains are never active). */
    public boolean isEffectivelyActive(UUID id) {
        Tenant tenant = byId.get(id);
        if (tenant == null || tenant.getStatus() != RecordStatus.ACTIVE || reachesCycle(id)) {
            return false;
        }
        return blockingAncestor(id) == null;
    }

    /** Nearest LOCKED master of {@code id}, or {@code null} when no master blocks it. */
    public Tenant blockingAncestor(UUID id) {
        for (Tenant ancestor : ancestors(id)) {
            if (ancestor.getStatus() != RecordStatus.ACTIVE) {
                return ancestor;
            }
        }
        return null;
    }

    public RecordStatus effectiveStatus(UUID id) {
        return isEffectivelyActive(id) ? RecordStatus.ACTIVE : RecordStatus.LOCKED;
    }

    public int depth(UUID id) {
        return ancestors(id).size();
    }

    public List<Tenant> children(UUID id) {
        return List.copyOf(children.getOrDefault(id, List.of()));
    }

    /** Every tenant below {@code id} (not including it), in tree order. */
    public List<Tenant> descendants(UUID id) {
        List<Tenant> result = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        seen.add(id);
        collect(id, result, seen);
        return result;
    }

    /** {@code ids} plus all their descendants. Unknown ids are dropped. */
    public Set<UUID> withDescendants(Collection<UUID> ids) {
        Set<UUID> result = new LinkedHashSet<>();
        for (UUID id : ids) {
            if (id != null && byId.containsKey(id) && result.add(id)) {
                descendants(id).forEach(t -> result.add(t.getId()));
            }
        }
        return result;
    }

    /**
     * Setting {@code newParentId} as master of {@code tenantId} would make the tenant its own ancestor
     * (self-reference included).
     */
    public boolean wouldCreateCycle(UUID tenantId, UUID newParentId) {
        if (newParentId == null || tenantId == null) {
            return false;
        }
        if (newParentId.equals(tenantId)) {
            return true;
        }
        return ancestors(newParentId).stream().anyMatch(t -> tenantId.equals(t.getId()));
    }

    /**
     * Every tenant, masters immediately followed by their children (depth-first, siblings by name).
     * Tenants whose master is missing are roots; tenants stuck in a cycle come last as roots.
     */
    public List<Node> treeOrder() {
        List<Node> result = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        List<Tenant> roots = byId.values().stream()
                .filter(t -> t.getParentTenantId() == null || !byId.containsKey(t.getParentTenantId()))
                .sorted(BY_NAME)
                .toList();
        for (Tenant root : roots) {
            walk(root, 0, result, seen);
        }
        byId.values().stream()
                .filter(t -> !seen.contains(t.getId()))
                .sorted(BY_NAME)
                .forEach(t -> walk(t, 0, result, seen));
        return result;
    }

    private void walk(Tenant tenant, int depth, List<Node> out, Set<UUID> seen) {
        if (!seen.add(tenant.getId())) {
            return;
        }
        out.add(new Node(tenant, depth));
        for (Tenant child : children.getOrDefault(tenant.getId(), List.of())) {
            walk(child, depth + 1, out, seen);
        }
    }

    private void collect(UUID id, List<Tenant> out, Set<UUID> seen) {
        for (Tenant child : children.getOrDefault(id, List.of())) {
            if (seen.add(child.getId())) {
                out.add(child);
                collect(child.getId(), out, seen);
            }
        }
    }
}
