# Olympus API contract

All browser traffic goes through **one origin**: the frontend nginx (`http://localhost:3000`) serves the SPA and
proxies `/api/**` to the **gateway** (`gateway:8080`). The gateway routes by prefix:

| Public prefix                  | Target service            | Rewritten to |
|--------------------------------|---------------------------|--------------|
| `/api/auth/**`                 | `auth-service:8081`       | `/**`        |
| `/api/registry/**`             | `registry-service:8082`   | `/**`        |
| `/api/core/**`                 | `core-service:8083`       | `/**`        |
| `/api/modules/{routePrefix}/**`| module `baseUrl` (dynamic, from the registry) | `/**` |

Authentication: `Authorization: Bearer <accessToken>` (RS256 JWT). JWKS: `GET /api/auth/.well-known/jwks.json`.

Errors use RFC 7807 problem details: `{ "type", "title", "status", "detail", "instance" }` (+ optional `errors: {field: msg}` on 400).
Pagination responses: `{ "content": [...], "page": 0, "size": 20, "totalElements": 42, "totalPages": 3 }`.
Paged endpoints accept `?page=0&size=20&q=<search>`.
Timestamps are ISO-8601 UTC strings.

## JWT access token claims

```json
{
  "iss": "olympus", "sub": "<userId uuid>", "aud": ["olympus"], "exp": 0, "iat": 0, "jti": "<uuid>",
  "username": "rootuser", "name": "Root User", "email": "root@olympus.local",
  "tenant": "default", "tid": "<tenant uuid>",
  "root": true,
  "perms": ["USER_LIST", "EXAMPLE_TASK_READ"],
  "groups": ["Root Group"],
  "locale": "en"
}
```

`root: true` means the user bypasses every permission check (rootuser and members of a group flagged `root`).
Effective permissions = union(direct user permissions, permissions of every ACTIVE group the user belongs to).

## Auth service (`/api/auth`)

| Method | Path | Auth | Body / Notes | Response |
|---|---|---|---|---|
| POST | `/auth/login` | public | `{username, password, tenant?}` (tenant key optional; defaults to user's tenant) | `TokenResponse` |
| POST | `/auth/refresh` | public | `{refreshToken}` — rotates: old token is invalid afterwards; reusing an old one revokes the whole session family | `TokenResponse` |
| POST | `/auth/logout` | public | `{refreshToken}` — revokes the session family | 204 |
| POST | `/auth/password/forgot` | public | `{email}` — always 202; sends reset e-mail (or logs link if no SMTP) | 202 |
| POST | `/auth/password/reset` | public | `{token, newPassword}` | 204 |
| POST | `/auth/session/reissue` | authenticated | none — new session in the caller's home tenant (after a self tenant move) | `TokenResponse` |
| POST | `/auth/switch-tenant` | `TENANT_MANAGER` | `{tenantId}` | `TokenResponse` |
| GET  | `/me` | any | — | `Me` |
| PUT  | `/me` | any | `{name, email, mobile, locale, avatarFileId, tenantId?}` | `Me` |
| POST | `/me/password` | any | `{currentPassword, newPassword}` | 204 |
| GET  | `/.well-known/jwks.json` | public | — | JWKS |
| GET  | `/tenants/public/branding[?tenant={key}]` | public | branding for the login page (default tenant without `tenant`; 404 unknown/locked) | `Branding` |

`TokenResponse` = `{ accessToken, refreshToken, tokenType: "Bearer", expiresIn (seconds), user: Me }`

`Me` = `{ id, username, name, email, mobile, locale, avatarFileId, root, permissions: string[], groups: [{id,name}], tenant: {id, key, name, appName, paletteId, iconId, showAds, adClient, adSlot, analyticsId}, signInCount, lastSignInAt, lastSignInIp }`

### Users — `/users`
Permissions: list `USER_LIST`, get `USER_VIEW`, create `USER_CREATE`, update `USER_EDIT`, delete `USER_REMOVE`, lock/unlock `USER_LOCK`.
Users are scoped to the caller's tenant unless the caller has `USER_VIEW_ALL_DATA` (then `?allTenants=true` is honoured).

| Method | Path | Body |
|---|---|---|
| GET | `/users?page&size&q&allTenants` | → `Page<User>` |
| GET | `/users/{id}` | → `User` |
| POST | `/users` | `{username, name, email, mobile?, password, locale?, groupIds: [], permissions: [], tenantId?}` → `User` |
| PUT | `/users/{id}` | `{name, email, mobile?, locale?, groupIds, permissions, avatarFileId?, tenantId?}` → `User` (see *Moving a user to another tenant*) |
| PUT | `/users/{id}/password` | `{newPassword}` → 204 (`USER_EDIT`) |
| PATCH | `/users/{id}/lock` / `/users/{id}/unlock` | → `User` |
| DELETE | `/users/{id}` | 204 (rootuser cannot be deleted/locked) |

`User` = `{ id, username, name, email, mobile, locale, status: "ACTIVE"|"LOCKED", systemUser (true for rootuser), root, tenantId, tenantKey, tenantName, groupIds: [], groups: [{id,name}], permissions: [] (direct), effectivePermissions: [], avatarFileId, signInCount, currentSignInAt, currentSignInIp, lastSignInAt, lastSignInIp, createdAt, updatedAt }`

#### Moving a user to another tenant
`PUT /users/{id}` with a `tenantId` different from the user's current tenant moves the user. Omitted/`null`/same tenant = no move.
- Caller must hold **`TENANT_LIST` and `TENANT_EDIT`** (root bypasses); otherwise `403` and nothing changes. Destination must exist (`404`) and be `ACTIVE` (`400`).
- `rootuser` may be moved by root (another root caller, or rootuser from **My profile**). The account is not deleted and group membership is not changed by the move. A request that also changes rootuser's groups or direct permissions is still `403`. Callers who are not root still cannot edit rootuser.
- The same move is available on `PUT /me` with an optional `tenantId` (profile). Omitted or unchanged = no move. Groups and direct permissions are not part of that body, so they stay. The returned `Me.tenant` is still the session tenant until the client reissues.
- Groups and direct permissions are platform-wide (not tenant-scoped) and are kept. Every refresh token of the moved user is revoked (their access token expires on its normal TTL). Audited as `MOVE_TENANT` (`from`, `to`, `by`).
- Users with `TENANT_MANAGER` only switch *their own* working tenant (`/auth/switch-tenant`); that is a different feature.
- After moving **themselves**, the client calls `POST /auth/session/reissue` (authenticated, no extra permission): new tokens in the caller's current home tenant (`TokenResponse`, audited `SESSION_REISSUE`).

### Groups — `/groups`
Permissions: `GROUP_LIST`, `GROUP_CREATE`, `GROUP_EDIT`, `GROUP_REMOVE`.

`Group` = `{ id, name, description, status: "ACTIVE"|"LOCKED", root (bool, read-only for "Root Group"), systemGroup, permissions: [], memberCount, createdAt, updatedAt }`

| Method | Path | Body |
|---|---|---|
| GET | `/groups?page&size&q` | → `Page<Group>` |
| GET | `/groups/all` | → `Group[]` (for pickers) |
| GET | `/groups/{id}` | → `Group` |
| GET | `/groups/{id}/members` | → `User[]` (summary) |
| POST | `/groups` | `{name, description, permissions}` |
| PUT | `/groups/{id}` | `{name, description, permissions}` |
| PATCH | `/groups/{id}/lock` / `/unlock` | |
| DELETE | `/groups/{id}` | 204 (Root Group cannot be deleted) |

### Tenants — `/tenants`
Permissions: `TENANT_LIST`, `TENANT_CREATE`, `TENANT_EDIT`, `TENANT_REMOVE`; switching requires `TENANT_MANAGER`.

`Tenant` = `{ id, key, name, appName (1–40 chars, trimmed, no control characters; default "Olympus"), paletteId ("olympus"|"forest"|"sunset"|"slate"|"ocean"|"amber"|"violet"|"crimson"; default "olympus"), iconId (stable mark id, default "olympus"; catalog in [branding.md](branding.md); unknown id → 400 on write, read back as "olympus" if a stored value is no longer in the catalog), status: "ACTIVE"|"LOCKED", showAds, adClient, adSlot, analyticsId, sendAuthEmail, emailUseTenantConfig, emailFrom, smtpHost, smtpPort, smtpUsername, smtpPasswordSet (bool; password is write-only via `smtpPassword`), smtpTls, userCount, createdAt, updatedAt }`

| Method | Path |
|---|---|
| GET | `/tenants?page&size&q` → `Page<Tenant>` (administration: active and locked) ; `/tenants/all` → `Tenant[]` (**ACTIVE only**, for the move select and the header switcher) |
| GET | `/tenants/{id}` |
| POST | `/tenants` (body = Tenant fields + optional `smtpPassword`) |
| PUT | `/tenants/{id}` |
| PATCH | `/tenants/{id}/lock` / `/unlock` |
| DELETE | `/tenants/{id}` (default tenant cannot be deleted) |

## Registry service (`/api/registry`)

`Module` = `{ id, key, name, description, version, baseUrl, routePrefix, healthPath, uiUrl, icon, enabled, healthStatus: "UP"|"DOWN"|"UNKNOWN", lastHealthCheckAt, lastHealthError, menuItems: MenuItem[], permissions: [{key, description}], publicPaths: string[], i18n: { [lang]: object }, createdAt, updatedAt }`

`MenuItem` = `{ label, labelKey?, path, icon?, permission? }` (`labelKey` is resolved in the i18n namespace = module key)

| Method | Path | Permission | Notes |
|---|---|---|---|
| GET | `/modules` | `MODULE_LIST` | → `Module[]` |
| GET | `/modules/{id}` | `MODULE_LIST` | |
| POST | `/modules/manifest-preview` | `MODULE_MANAGE` | `{baseUrl}` → `Manifest` fetched from `{baseUrl}/.well-known/module-manifest` |
| POST | `/modules` | `MODULE_MANAGE` | `{key, name, description, version, baseUrl, routePrefix, healthPath, uiUrl, icon, enabled, menuItems, permissions, publicPaths, i18n}` (all except key/name/baseUrl/routePrefix optional; if `importManifest: true` they are filled from the manifest) |
| PUT | `/modules/{id}` | `MODULE_MANAGE` | same body |
| PATCH | `/modules/{id}/enable` / `/disable` | `MODULE_MANAGE` | |
| POST | `/modules/{id}/refresh-manifest` | `MODULE_MANAGE` | re-reads manifest (permissions, menu, i18n) |
| POST | `/modules/{id}/health-check` | `MODULE_MANAGE` | → `Module` |
| DELETE | `/modules/{id}` | `MODULE_MANAGE` | |
| GET | `/permissions` | any authenticated | → `[{key, description, source: "core"|<moduleKey>, category}]` — full catalog for permission pickers |
| GET | `/ui/modules` | any authenticated | → enabled modules with menu items filtered by caller permissions: `[{key, name, icon, routePrefix, uiUrl, menuItems, i18n}]` |
| GET | `/internal/routes` | `X-Internal-Key` | used by the gateway |

`Manifest` (served by every module at `GET /.well-known/module-manifest`):

```json
{
  "key": "example", "name": "Example Tasks", "version": "1.0.0", "description": "Demo plugin",
  "routePrefix": "example", "healthPath": "/actuator/health",
  "ui": { "url": "/api/modules/example/ui/index.html", "icon": "checklist" },
  "menu": [ { "label": "Tasks", "labelKey": "menu.tasks", "path": "tasks", "icon": "list-check", "permission": "EXAMPLE_TASK_READ" } ],
  "permissions": [ { "key": "EXAMPLE_TASK_READ", "description": "Read tasks" } ],
  "publicPaths": [ "/ui/**", "/.well-known/**", "/actuator/health" ],
  "i18n": { "en": { "menu": { "tasks": "Tasks" } }, "pt-BR": { "menu": { "tasks": "Tarefas" } } }
}
```

Module permission keys must start with `<KEY_UPPERCASE>_` (the registry rejects others).

## Core service (`/api/core`)

### Audit — `AUDIT_LIST`
`GET /audit?page&size&q&entity&action&tenant` → `Page<AuditEvent>`;
`AuditEvent` = `{ id, service, entity, entityId, action: "CREATE"|"UPDATE"|"DELETE"|"LOGIN"|"LOGOUT"|..., tenantKey, actorId, actorUsername, details (string/JSON), occurredAt }`.
`POST /internal/audit` (`X-Internal-Key`) — services publish events.

### Files
| Method | Path | Notes |
|---|---|---|
| POST | `/files` (multipart: `file`, `entity`, `entityId`, `publicRead`=false) | any authenticated (`FILE_UPLOAD` or editing own avatar: `entity=user&entityId=<self>`) → `FileMeta` |
| GET | `/files?entity&entityId` | → `FileMeta[]` |
| GET | `/files/{id}` | → `FileMeta` |
| GET | `/files/{id}/content` | public if `publicRead`, else bearer token |
| DELETE | `/files/{id}` | owner or `FILE_UPLOAD` |

`FileMeta` = `{ id, tenantKey, entity, entityId, originalName, contentType, size, publicRead, url: "/api/core/files/{id}/content", uploadedBy, createdAt }`

### Custom user fields (per tenant) — manage requires `CUSTOM_FIELD_MANAGE`
`CustomField` = `{ id, name, label, type: "TEXT"|"TEXTAREA"|"NUMBER"|"DATE"|"CHECKBOX"|"SELECT"|"SELECT_MULTIPLE"|"RADIO", defaultValue, required, sortOrder, options: string[] }`

| Method | Path |
|---|---|
| GET | `/custom-fields` (any authenticated, caller's tenant) |
| POST / PUT `/{id}` / DELETE `/{id}` | `/custom-fields` |
| GET | `/custom-fields/values/{userId}` → `[{fieldId, value}]` (`USER_VIEW` or self) |
| PUT | `/custom-fields/values/{userId}` body `[{fieldId, value}]` (`USER_EDIT` or self); multi-values joined with `,` like the original |

### Branding — per tenant
`Branding` = `{ appName, paletteId, iconId }`, the same values as on `Tenant`. Set on `POST /tenants` / `PUT /tenants/{id}`
(blank or omitted keeps the current value on update; unknown `paletteId`, unknown `iconId` or invalid name → 400).
Read publicly via `GET /api/auth/tenants/public/branding[?tenant={key}]`; there is no core-service branding endpoint.

## Core permission catalog

`USER_LIST, USER_VIEW, USER_CREATE, USER_EDIT, USER_REMOVE, USER_LOCK, USER_VIEW_ALL_DATA,
GROUP_LIST, GROUP_CREATE, GROUP_EDIT, GROUP_REMOVE,
TENANT_LIST, TENANT_CREATE, TENANT_EDIT, TENANT_REMOVE, TENANT_MANAGER,
MODULE_LIST, MODULE_MANAGE, AUDIT_LIST, CUSTOM_FIELD_MANAGE, FILE_UPLOAD`

## Module UI bridge (iframe + postMessage)

The host renders enabled modules at `/m/{moduleKey}/{path}` inside an `<iframe src="{uiUrl}#/{path}">`.
Protocol (all messages are objects with a `type`):

- module → host: `{type: "olympus:ready"}` on load; `{type: "olympus:token-request"}` when it needs a fresh token;
  `{type: "olympus:navigate", path}` to change the host URL; `{type: "olympus:notify", level: "info"|"error"|"success", message}`.
- host → module: `{type: "olympus:context", token, user: Me, locale, colorScheme: "light"|"dark", apiBase: "/api/modules/{routePrefix}", path}`
  sent after `ready`, on every token refresh, language change and theme change.

The host only accepts messages whose `event.origin` matches the iframe origin and only posts to that origin.
