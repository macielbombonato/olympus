/**
 * Tenants offered by selectors. Locked tenants, and children blocked by a locked master (`effectiveStatus`), stay
 * on the administration screen only.
 */
export function activeTenants<T extends { status: string; effectiveStatus?: string | null }>(
  tenants: readonly T[] | null | undefined,
): T[] {
  if (!tenants) return [];
  return tenants.filter((tenant) => (tenant.effectiveStatus ?? tenant.status) === 'ACTIVE');
}
