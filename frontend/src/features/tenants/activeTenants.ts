/** Tenants offered by the move-user select. Locked tenants stay on the administration screen. */
export function activeTenants<T extends { status: string }>(tenants: readonly T[] | null | undefined): T[] {
  if (!tenants) return [];
  return tenants.filter((tenant) => tenant.status === 'ACTIVE');
}
