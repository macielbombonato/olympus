export const P = {
  USER_LIST: 'USER_LIST',
  USER_VIEW: 'USER_VIEW',
  USER_CREATE: 'USER_CREATE',
  USER_EDIT: 'USER_EDIT',
  USER_REMOVE: 'USER_REMOVE',
  USER_LOCK: 'USER_LOCK',
  USER_VIEW_ALL_DATA: 'USER_VIEW_ALL_DATA',
  GROUP_LIST: 'GROUP_LIST',
  GROUP_CREATE: 'GROUP_CREATE',
  GROUP_EDIT: 'GROUP_EDIT',
  GROUP_REMOVE: 'GROUP_REMOVE',
  TENANT_LIST: 'TENANT_LIST',
  TENANT_CREATE: 'TENANT_CREATE',
  TENANT_EDIT: 'TENANT_EDIT',
  TENANT_REMOVE: 'TENANT_REMOVE',
  TENANT_MANAGER: 'TENANT_MANAGER',
  MODULE_LIST: 'MODULE_LIST',
  MODULE_MANAGE: 'MODULE_MANAGE',
  MODULE_DEPLOY: 'MODULE_DEPLOY',
  AUDIT_LIST: 'AUDIT_LIST',
  CUSTOM_FIELD_MANAGE: 'CUSTOM_FIELD_MANAGE',
  FILE_UPLOAD: 'FILE_UPLOAD',
  BACKUP_EXPORT: 'BACKUP_EXPORT',
  BACKUP_IMPORT: 'BACKUP_IMPORT',
  SSO_MANAGE: 'SSO_MANAGE',
  SSO_GLOBAL_MANAGE: 'SSO_GLOBAL_MANAGE',
} as const;

export type CorePermission = (typeof P)[keyof typeof P];

/** Settings page (menu + route): visible with ANY of these. Each action inside checks its own permission. */
export const SETTINGS_PERMISSIONS: readonly CorePermission[] = [P.BACKUP_EXPORT, P.BACKUP_IMPORT];

export interface PermissionSubject {
  root: boolean;
  permissions: readonly string[];
}

/** Root bypasses every check; otherwise the permission must be in the effective set. */
export function hasPermission(subject: PermissionSubject | null | undefined, permission: string): boolean {
  if (!subject) return false;
  if (subject.root) return true;
  return subject.permissions.includes(permission);
}

export function hasAnyPermission(
  subject: PermissionSubject | null | undefined,
  permissions: readonly string[],
): boolean {
  if (!subject) return false;
  if (subject.root) return true;
  return permissions.some((p) => subject.permissions.includes(p));
}

/** Moving a user to another tenant needs both listing and editing tenants (root always can). */
export function canMoveUsersBetweenTenants(subject: PermissionSubject | null | undefined): boolean {
  return hasPermission(subject, P.TENANT_LIST) && hasPermission(subject, P.TENANT_EDIT);
}

/** Effective permissions = direct ∪ permissions of every ACTIVE group (mirrors the backend rule). */
export function effectivePermissions(
  direct: readonly string[],
  groups: readonly { status: string; permissions: readonly string[] }[],
): string[] {
  const set = new Set(direct);
  for (const g of groups) {
    if (g.status === 'ACTIVE') g.permissions.forEach((p) => set.add(p));
  }
  return [...set].sort();
}
