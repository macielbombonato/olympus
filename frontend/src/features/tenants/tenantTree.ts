/**
 * Presentation helpers for the master → child tenant tree. The backend already sends tenants in tree order with
 * their `depth` and decides who may access what; these helpers only shape labels and option lists.
 */

interface TreeTenant {
  id: string;
  name: string;
  key: string;
  depth?: number | null;
  parentTenantId?: string | null;
}

/** "Name (key)" indented by depth, for Select/MultiSelect options. */
export function tenantOptionLabel(tenant: TreeTenant): string {
  const depth = Math.max(0, tenant.depth ?? 0);
  const prefix = depth > 0 ? `${'\u2003'.repeat(depth - 1)}↳ ` : '';
  return `${prefix}${tenant.name} (${tenant.key})`;
}

/** `rootId` and every tenant below it in `tenants` (cycle-safe). */
export function subtreeIds(tenants: readonly TreeTenant[], rootId: string): Set<string> {
  const result = new Set<string>([rootId]);
  let grew = true;
  while (grew) {
    grew = false;
    for (const tenant of tenants) {
      if (tenant.parentTenantId && result.has(tenant.parentTenantId) && !result.has(tenant.id)) {
        result.add(tenant.id);
        grew = true;
      }
    }
  }
  return result;
}

/** Options in the given (tree) order, skipping `exclude`. */
export function tenantOptions(
  tenants: readonly TreeTenant[] | null | undefined,
  exclude: ReadonlySet<string> = new Set(),
): { value: string; label: string }[] {
  return (tenants ?? []).filter((tn) => !exclude.has(tn.id)).map((tn) => ({ value: tn.id, label: tenantOptionLabel(tn) }));
}
