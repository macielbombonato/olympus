import { P } from '../../auth/permissions';

/** Base64url payload segment for unsigned test JWTs. */
export function jwtPart(value: unknown): string {
  const bytes = new TextEncoder().encode(JSON.stringify(value));
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}
import type {
  AccessibleTenant,
  AuditEvent,
  CustomField,
  Group,
  Me,
  MeTenant,
  Module,
  Page,
  PermissionDef,
  Tenant,
  UiModule,
  User,
} from '../../api/types';

export const meTenant: MeTenant = {
  id: 'ten-1',
  key: 'acme',
  name: 'Acme',
  appName: 'Acme App',
  paletteId: 'olympus',
  iconId: 'bolt',
  showAds: false,
  adClient: null,
  adSlot: null,
  analyticsId: null,
};

export function makeMe(partial: Partial<Me> = {}): Me {
  return {
    id: 'user-1',
    username: 'ada',
    name: 'Ada Lovelace',
    email: 'ada@acme.test',
    mobile: '+5511999999999',
    locale: 'en',
    avatarFileId: 'file-1',
    root: false,
    permissions: Object.values(P),
    groups: [{ id: 'g1', name: 'Admins' }],
    tenant: meTenant,
    signInCount: 4,
    lastSignInAt: '2026-06-01T12:00:00.000Z',
    lastSignInIp: '10.0.0.8',
    ...partial,
  };
}

export function makeUser(partial: Partial<User> = {}): User {
  return {
    id: 'user-2',
    username: 'grace',
    name: 'Grace Hopper',
    email: 'grace@acme.test',
    mobile: null,
    locale: 'pt-BR',
    status: 'ACTIVE',
    systemUser: false,
    root: false,
    tenantId: 'ten-1',
    tenantKey: 'acme',
    tenantName: 'Acme',
    groupIds: ['g1'],
    groups: [
      { id: 'g1', name: 'Admins' },
      { id: 'g2', name: 'Ops' },
      { id: 'g3', name: 'Audit' },
      { id: 'g4', name: 'Extra' },
    ],
    permissions: ['USER_VIEW'],
    effectivePermissions: ['USER_VIEW', 'USER_LIST'],
    avatarFileId: null,
    signInCount: 2,
    currentSignInAt: '2026-06-02T08:00:00.000Z',
    currentSignInIp: '10.1.1.1',
    lastSignInAt: '2026-05-01T08:00:00.000Z',
    lastSignInIp: '10.1.1.2',
    createdAt: '2026-01-01T00:00:00.000Z',
    updatedAt: '2026-06-01T00:00:00.000Z',
    tenantIds: ['ten-1'],
    tenants: [{ id: 'ten-1', key: 'acme', name: 'Acme' }],
    ...partial,
  };
}

export function makeGroup(partial: Partial<Group> = {}): Group {
  return {
    id: 'g1',
    name: 'Admins',
    description: 'Platform administrators',
    status: 'ACTIVE',
    root: false,
    systemGroup: false,
    permissions: ['USER_LIST', 'USER_VIEW'],
    memberCount: 2,
    createdAt: '2026-01-01T00:00:00.000Z',
    updatedAt: '2026-06-01T00:00:00.000Z',
    ...partial,
  };
}

export function makeTenant(partial: Partial<Tenant> = {}): Tenant {
  return {
    id: 'ten-1',
    key: 'acme',
    name: 'Acme',
    appName: 'Acme App',
    paletteId: 'forest',
    iconId: 'leaf',
    status: 'ACTIVE',
    showAds: true,
    adClient: 'ca-pub-1',
    adSlot: 'slot-1',
    analyticsId: 'G-TEST123',
    sendAuthEmail: true,
    emailUseTenantConfig: true,
    emailFrom: 'ops@acme.test',
    smtpHost: 'smtp.acme.test',
    smtpPort: 587,
    smtpUsername: 'ops',
    smtpPasswordSet: true,
    smtpTls: true,
    userCount: 3,
    createdAt: '2026-01-01T00:00:00.000Z',
    updatedAt: '2026-06-01T00:00:00.000Z',
    effectiveStatus: partial.status ?? 'ACTIVE',
    parentTenantId: null,
    parentTenantName: null,
    blockedByTenantName: null,
    depth: 0,
    childCount: 0,
    defaultTenant: false,
    ...partial,
  };
}

export function makeAccessibleTenant(partial: Partial<AccessibleTenant> = {}): AccessibleTenant {
  return {
    id: 'ten-1',
    key: 'acme',
    name: 'Acme',
    appName: 'Acme App',
    paletteId: 'forest',
    iconId: 'leaf',
    parentTenantId: null,
    depth: 0,
    home: false,
    current: false,
    ...partial,
  };
}

export function makeModule(partial: Partial<Module> = {}): Module {
  return {
    id: 'mod-1',
    key: 'tasks',
    name: 'Tasks',
    description: 'Task board',
    version: '1.2.0',
    baseUrl: 'http://tasks:8090',
    routePrefix: 'tasks',
    healthPath: '/actuator/health',
    uiUrl: '/api/modules/tasks/ui/index.html',
    icon: 'checklist',
    enabled: true,
    healthStatus: 'UP',
    lastHealthCheckAt: '2026-06-01T00:00:00.000Z',
    lastHealthError: null,
    menuItems: [{ label: 'Board', path: 'board', icon: 'table', permission: 'TASK_VIEW' }],
    permissions: [{ key: 'TASK_VIEW', description: 'View tasks' }],
    publicPaths: ['/health'],
    i18n: { en: { 'menu.board': 'Board' } },
    createdAt: '2026-01-01T00:00:00.000Z',
    updatedAt: '2026-06-01T00:00:00.000Z',
    ...partial,
  };
}

export function makeUiModule(partial: Partial<UiModule> = {}): UiModule {
  const m = makeModule();
  return {
    key: m.key,
    name: m.name,
    icon: m.icon,
    routePrefix: m.routePrefix,
    uiUrl: m.uiUrl,
    menuItems: m.menuItems,
    i18n: m.i18n,
    ...partial,
  };
}

export function makeAudit(partial: Partial<AuditEvent> = {}): AuditEvent {
  return {
    id: 'aud-1',
    service: 'auth',
    entity: 'User',
    entityId: 'user-2-long',
    action: 'UPDATE',
    tenantKey: 'acme',
    actorId: 'user-1',
    actorUsername: 'ada',
    details: JSON.stringify({ field: 'name' }),
    occurredAt: '2026-06-01T12:00:00.000Z',
    ...partial,
  };
}

export function makeField(partial: Partial<CustomField> = {}): CustomField {
  return {
    id: 'cf-1',
    name: 'costCenter',
    label: 'Cost center',
    type: 'TEXT',
    defaultValue: null,
    required: true,
    sortOrder: 10,
    options: [],
    ...partial,
  };
}

export const catalog: PermissionDef[] = [
  { key: 'USER_LIST', description: 'List users', source: 'core', category: 'users' },
  { key: 'USER_VIEW', description: 'View a user', source: 'core', category: 'users' },
  { key: 'TASK_VIEW', description: 'View tasks', source: 'tasks', category: null },
];

export function pageOf<T>(content: T[], extra: Partial<Page<T>> = {}): Page<T> {
  return {
    content,
    page: 0,
    size: 20,
    totalElements: content.length,
    totalPages: content.length ? 1 : 0,
    ...extra,
  };
}
