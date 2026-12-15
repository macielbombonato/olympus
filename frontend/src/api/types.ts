/* Types mirroring docs/api-contract.md. Keep in sync with the backend contract. */

export type Status = 'ACTIVE' | 'LOCKED';

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface PageParams {
  page?: number;
  size?: number;
  q?: string;
}

export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  errors?: Record<string, string>;
}

export interface IdName {
  id: string;
  name: string;
}

export interface MeTenant {
  id: string;
  key: string;
  name: string;
  appName: string;
  paletteId: string;
  iconId: string;
  showAds: boolean;
  adClient: string | null;
  adSlot: string | null;
  analyticsId: string | null;
}

export interface Me {
  id: string;
  username: string;
  name: string;
  email: string;
  mobile: string | null;
  locale: string | null;
  avatarFileId: string | null;
  root: boolean;
  permissions: string[];
  groups: IdName[];
  tenant: MeTenant;
  signInCount: number;
  lastSignInAt: string | null;
  lastSignInIp: string | null;
}

export interface TokenResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: 'Bearer';
  expiresIn: number;
  user: Me;
}

export interface JwtClaims {
  iss: string;
  sub: string;
  aud: string[] | string;
  exp: number;
  iat: number;
  jti: string;
  username: string;
  name: string;
  email: string;
  tenant: string;
  tid: string;
  root: boolean;
  perms: string[];
  groups: string[];
  locale: string;
}

export interface LoginRequest {
  username: string;
  password: string;
  tenant?: string;
}

export interface UpdateMeRequest {
  name: string;
  email: string;
  mobile?: string | null;
  locale?: string | null;
  avatarFileId?: string | null;
  /** Destination home tenant. Omitted or unchanged = no move; requires TENANT_LIST + TENANT_EDIT (else 403). */
  tenantId?: string | null;
}

export interface User {
  id: string;
  username: string;
  name: string;
  email: string;
  mobile: string | null;
  locale: string | null;
  status: Status;
  systemUser: boolean;
  root: boolean;
  tenantId: string;
  tenantKey: string;
  tenantName: string;
  groupIds: string[];
  groups: IdName[];
  permissions: string[];
  effectivePermissions: string[];
  avatarFileId: string | null;
  signInCount: number;
  currentSignInAt: string | null;
  currentSignInIp: string | null;
  lastSignInAt: string | null;
  lastSignInIp: string | null;
  createdAt: string;
  updatedAt: string;
  /** Directly authorized tenants (home included). Children of each one are inherited, not listed. */
  tenantIds: string[];
  tenants: TenantRef[];
}

export interface TenantRef {
  id: string;
  key: string;
  name: string;
}

export interface CreateUserRequest {
  username: string;
  name: string;
  email: string;
  mobile?: string | null;
  password: string;
  locale?: string | null;
  groupIds: string[];
  permissions: string[];
  tenantId?: string;
  /** Extra authorized tenants (the home is always added). Requires TENANT_LIST + TENANT_EDIT. */
  tenantIds?: string[];
}

export interface UpdateUserRequest {
  name: string;
  email: string;
  mobile?: string | null;
  locale?: string | null;
  groupIds: string[];
  permissions: string[];
  avatarFileId?: string | null;
  /** Destination tenant; only honoured for callers with TENANT_LIST + TENANT_EDIT (else 403). rootuser may be moved. */
  tenantId?: string;
  /** Authorized tenants (home always kept). Omitted = unchanged; a change requires TENANT_LIST + TENANT_EDIT. */
  tenantIds?: string[];
}

export interface Group {
  id: string;
  name: string;
  description: string | null;
  status: Status;
  root: boolean;
  systemGroup: boolean;
  permissions: string[];
  memberCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface GroupRequest {
  name: string;
  description?: string | null;
  permissions: string[];
}

export interface Tenant {
  id: string;
  key: string;
  name: string;
  appName: string;
  paletteId: string;
  iconId: string;
  status: Status;
  showAds: boolean;
  adClient: string | null;
  adSlot: string | null;
  analyticsId: string | null;
  sendAuthEmail: boolean;
  emailUseTenantConfig: boolean;
  emailFrom: string | null;
  smtpHost: string | null;
  smtpPort: number | null;
  smtpUsername: string | null;
  smtpPasswordSet: boolean;
  smtpTls: boolean;
  userCount: number;
  createdAt: string;
  updatedAt: string;
  /** Computed: LOCKED when the tenant or any master is locked (its own `status` is kept). */
  effectiveStatus: Status;
  parentTenantId: string | null;
  parentTenantName: string | null;
  /** Name of the nearest locked master, when that is what blocks this tenant. */
  blockedByTenantName: string | null;
  /** 0 = no master. */
  depth: number;
  childCount: number;
  defaultTenant: boolean;
}

export type TenantRequest = Omit<
  Tenant,
  | 'id'
  | 'smtpPasswordSet'
  | 'userCount'
  | 'createdAt'
  | 'updatedAt'
  | 'effectiveStatus'
  | 'parentTenantName'
  | 'blockedByTenantName'
  | 'depth'
  | 'childCount'
  | 'defaultTenant'
> & { smtpPassword?: string };

/** A tenant the signed-in user may switch to (GET /auth/me/tenants), in tree order. */
export interface AccessibleTenant {
  id: string;
  key: string;
  name: string;
  appName: string;
  paletteId: string;
  iconId: string;
  parentTenantId: string | null;
  depth: number;
  home: boolean;
  current: boolean;
}

export type HealthStatus = 'UP' | 'DOWN' | 'UNKNOWN';

export interface MenuItem {
  label: string;
  labelKey?: string | null;
  path: string;
  icon?: string | null;
  permission?: string | null;
}

export interface ModulePermission {
  key: string;
  description: string;
}

export type I18nBundles = Record<string, Record<string, unknown>>;

export interface Module {
  id: string;
  key: string;
  name: string;
  description: string | null;
  version: string | null;
  baseUrl: string;
  routePrefix: string;
  healthPath: string | null;
  uiUrl: string | null;
  icon: string | null;
  enabled: boolean;
  healthStatus: HealthStatus;
  lastHealthCheckAt: string | null;
  lastHealthError: string | null;
  menuItems: MenuItem[];
  permissions: ModulePermission[];
  publicPaths: string[];
  i18n: I18nBundles | null;
  createdAt: string;
  updatedAt: string;
}

export interface ModuleRequest {
  key: string;
  name: string;
  description?: string | null;
  version?: string | null;
  baseUrl: string;
  routePrefix: string;
  healthPath?: string | null;
  uiUrl?: string | null;
  icon?: string | null;
  enabled?: boolean;
  menuItems?: MenuItem[];
  permissions?: ModulePermission[];
  publicPaths?: string[];
  i18n?: I18nBundles | null;
  importManifest?: boolean;
}

export interface Manifest {
  key: string;
  name: string;
  version?: string;
  description?: string;
  routePrefix: string;
  healthPath?: string;
  ui?: { url?: string; icon?: string };
  menu?: MenuItem[];
  permissions?: ModulePermission[];
  publicPaths?: string[];
  i18n?: I18nBundles;
}

export interface UiModule {
  key: string;
  name: string;
  icon: string | null;
  routePrefix: string;
  uiUrl: string | null;
  menuItems: MenuItem[];
  i18n: I18nBundles | null;
}

export interface PermissionDef {
  key: string;
  description: string;
  source: string;
  category: string | null;
}

export interface AuditEvent {
  id: string;
  service: string;
  entity: string;
  entityId: string | null;
  action: string;
  tenantKey: string | null;
  actorId: string | null;
  actorUsername: string | null;
  details: string | null;
  occurredAt: string;
}

export interface AuditParams extends PageParams {
  entity?: string;
  action?: string;
  tenant?: string;
}

export interface FileMeta {
  id: string;
  tenantKey: string;
  entity: string;
  entityId: string;
  originalName: string;
  contentType: string;
  size: number;
  publicRead: boolean;
  url: string;
  uploadedBy: string;
  createdAt: string;
}

export const CUSTOM_FIELD_TYPES = [
  'TEXT',
  'TEXTAREA',
  'NUMBER',
  'DATE',
  'CHECKBOX',
  'SELECT',
  'SELECT_MULTIPLE',
  'RADIO',
] as const;

export type CustomFieldType = (typeof CUSTOM_FIELD_TYPES)[number];

export interface CustomField {
  id: string;
  name: string;
  label: string;
  type: CustomFieldType;
  defaultValue: string | null;
  required: boolean;
  sortOrder: number;
  options: string[];
}

export type CustomFieldRequest = Omit<CustomField, 'id'>;

export interface CustomFieldValue {
  fieldId: string;
  value: string | null;
}

/** Tenant branding: application name, palette and icon (public pre-login read and `Me.tenant`). */
export interface Branding {
  appName: string;
  paletteId: string;
  iconId: string;
}

export const SSO_PROVIDER_TYPES = ['OIDC'] as const;
export type SsoProviderType = (typeof SSO_PROVIDER_TYPES)[number];

/** Pre-login view of an enabled SSO provider; `startUrl` is an absolute path (`/api/auth/sso/...`). */
export interface PublicSsoProvider {
  key: string;
  displayName: string;
  startUrl: string;
}

/** Administration view of an SSO provider. The client secret is never returned, only `clientSecretSet`. */
export interface SsoProvider {
  id: string;
  key: string;
  type: SsoProviderType;
  displayName: string;
  issuerUri: string;
  clientId: string;
  clientSecretSet: boolean;
  scopes: string;
  enabled: boolean;
  global: boolean;
  tenantId: string | null;
  tenantKey: string | null;
  tenantName: string | null;
  allowedHostedDomain: string | null;
  redirectUri: string;
  /** False for a global provider when the caller lacks SSO_GLOBAL_MANAGE. */
  editable: boolean;
  createdAt: string | null;
  updatedAt: string | null;
}

/** `clientSecret` blank on update keeps the stored secret. `tenantId` is required unless `global`. */
export interface SsoProviderRequest {
  key: string;
  type: SsoProviderType;
  displayName: string;
  issuerUri: string;
  clientId: string;
  clientSecret: string;
  scopes: string;
  enabled: boolean;
  global: boolean;
  tenantId: string | null;
  allowedHostedDomain: string | null;
}

export type DeploymentSourceType = 'GIT' | 'ZIP';
export type DeploymentStatus = 'INSTALLING' | 'UPDATING' | 'RUNNING' | 'STOPPED' | 'FAILED' | 'UNKNOWN';

export interface DeployerStatus {
  enabled: boolean;
  reachable: boolean;
  message: string | null;
}

export interface HostedContainerState {
  name: string;
  service: string;
  state: string;
  health: string | null;
}

export interface ModuleDeployment {
  id: string;
  slug: string;
  sourceType: DeploymentSourceType;
  gitUrl: string | null;
  gitRef: string | null;
  archiveName: string | null;
  baseUrl: string | null;
  moduleId: string | null;
  status: DeploymentStatus;
  lastJobId: string | null;
  lastError: string | null;
  containers: HostedContainerState[];
  createdAt: string | null;
  updatedAt: string | null;
  createdBy: string | null;
  updatedBy: string | null;
}

export interface GitDeployPayload {
  slug: string;
  gitUrl: string;
  gitRef?: string;
  gitToken?: string;
  githubToken?: string;
  baseUrl?: string;
}

export interface UpdateDeployPayload {
  gitRef?: string;
  gitToken?: string;
  githubToken?: string;
  baseUrl?: string;
}

export interface DeploymentLogs {
  slug: string;
  source: 'job' | 'runtime';
  status: string | null;
  jobId: string | null;
  error: string | null;
  logs: string;
}
