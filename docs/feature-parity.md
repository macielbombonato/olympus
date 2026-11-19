# Feature parity: Apolo → Olympus

Inventory of [macielbombonato/apolo](https://github.com/macielbombonato/apolo) (Java 8 / Spring MVC
API + AngularJS web, modules `apolo-api`, `apolo-core`, `apolo-core-custom`, `apolo-web`) and where
each capability lives in Olympus.

Legend: ✅ ported · ➕ ported and extended · 🔁 replaced by an equivalent · ❌ not ported (see reasons)

## Authentication and accounts

| Apolo | Olympus | Status |
|---|---|---|
| `POST /login` with session/`token` column on `User` | `POST /api/auth/auth/login` → RS256 access JWT + opaque refresh token | 🔁 |
| Logout (`views/auth/logout.html`) | `POST /api/auth/auth/logout` revokes the refresh-token family | ➕ |
| Password stored with Spring Security encoder | BCrypt (strength 12) | ✅ |
| Forgot password (`resetPasswordToken`, `resetPasswordSentAt`, `forgot-password.html`) | `POST /auth/password/forgot` + `/auth/password/reset`, hashed single-use token with expiry, e-mail link (logged when no SMTP) | ✅ |
| Sign-in statistics (`signInCount`, `currentSignInAt/Ip`, `lastSignInAt/Ip`) | Same fields on `app_user`, shown on dashboard and profile | ✅ |
| Install wizard (`InstallController`, `install/new.html`) creating the first admin | `RootSeeder`: on first boot creates the default tenant, `Root Group`, `rootuser` (password from `OLYMPUS_ROOT_PASSWORD`) plus `Administrators` and `Users` groups | 🔁 |
| `ADMIN` permission / `UserStatus.ADMIN` (non-changeable super user) | `root` flag on the user and on `Root Group` → `root` JWT claim; bypasses every check; root users cannot be locked/deleted | 🔁 |
| `/me` page (`views/user/me.html`) | `/profile`: name, e-mail, mobile, language, avatar, change password, custom fields | ✅ |
| — | Access/refresh rotation with reuse detection, JWKS endpoint, `switch-tenant` | ➕ |

## Users, permission groups, permissions

| Apolo | Olympus | Status |
|---|---|---|
| User CRUD + list-all (`UserController`, `views/user/*`) | `/api/auth/users` (paged, search, `allTenants` with `USER_VIEW_ALL_DATA`), UI list/view/create/edit | ✅ |
| Lock / unlock user (`PATCH {id}/lock|unlock`) | Same verbs; `USER_LOCK` permission | ✅ |
| User picture upload (`POST {id}/picture`, avatar fields) | Core file storage (`/api/core/files`) + `avatarFileId` on the user | 🔁 |
| `UserStatus` ACTIVE/LOCKED | `RecordStatus` ACTIVE/LOCKED on users, groups and tenants | ✅ |
| Permission groups CRUD (`PermissionGroupController`, `views/permissionGroup/*`) | `/api/auth/groups` + members list + lock/unlock; UI with grouped permission picker | ✅ |
| Permissions only via groups | Groups **and** direct user grants; effective = union (see ADR 0004) | ➕ |
| `Permission` enum: `TENANT_*`, `USER_*`, `USER_VIEW_ALL_DATA`, `USER_MANAGER`, `PERMISSION_GROUP_*` | `CorePermission`: `TENANT_*`, `TENANT_MANAGER`, `USER_*`, `USER_LOCK`, `USER_VIEW_ALL_DATA`, `GROUP_*`, `MODULE_*`, `AUDIT_LIST`, `CUSTOM_FIELD_MANAGE`, `FILE_UPLOAD` | ✅ renamed (`PERMISSION_GROUP_*` → `GROUP_*`; `USER_MANAGER` split into `USER_EDIT`/`USER_LOCK`) |
| `StaticController` (`/static/permission`, `/user-status`, `/status`) | `/api/registry/permissions` (core + every module's permissions) and enums in the UI | 🔁 |
| — | Privilege-escalation guard: non-root users can only grant permissions they hold | ➕ |
| — | Module-declared permissions assignable to groups/users | ➕ |

## Tenants (multi-tenancy)

| Apolo | Olympus | Status |
|---|---|---|
| Tenant CRUD (`url`, `name`, `theme`, `status`) | `/api/auth/tenants` (`key`, `name`, `appName`, `paletteId`, `iconId`, `status`), lock/unlock | ✅ |
| `changeTenant/{id}` (`TENANT_MANAGER`) | `POST /auth/switch-tenant` issues new tokens for the target tenant | ✅ |
| URL-prefixed tenant routes (`/{tenant-url}/user`) | Tenant comes from the JWT (`tenant`/`tid` claims); optional tenant on login | 🔁 |
| Per-tenant theme | Tenant branding = `appName` + `paletteId` + `iconId` (see [branding.md](branding.md)); public `/tenants/public/branding?tenant={key}` brands the login page | ✅ |
| Per-tenant SMTP (`emailFrom`, `smtpHost/Port`, `useTLS`, `emailUseTenantConfig`, `sendAuthEmail`) | Same fields; SMTP password encrypted with AES-GCM (`OLYMPUS_ENCRYPTION_KEY`) | ✅ |
| Google AdSense per tenant (`showAds`, ad client, **3** ad slots) | `showAds`, `adClient`, **1** `adSlot`; `AdSlot` component renders only when enabled | ✅ (one slot; see below) |
| Google Analytics per tenant | `analyticsId`; loaded by the UI only when set | ✅ |

## Platform services

| Apolo | Olympus | Status |
|---|---|---|
| Audit trail (`AuditLog`, JPA `AuditListener`: entity, id, INSERT/UPDATE/DELETE, user, date) | `core-service` audit store; every service publishes events (`AuditPublisher`) incl. LOGIN/LOGOUT; `/audit` UI with filters | ➕ |
| File upload/download (`FileController`, `APOLO_UPLOADED_FILES`) | `core-service` files: metadata in DB, content on a volume (`OLYMPUS_FILES_DIR`), public or authenticated read, content-type allow-list, size limit | ✅ |
| User custom fields (`UserCustomField`, options, `FieldType` TEXT/TEXT_AREA/SELECT/SELECT_MULTIPLE/RADIO, default value) | `core-service` custom fields: same types plus NUMBER/DATE/CHECKBOX, required flag, ordering, server-side option validation; rendered on user form and profile | ➕ |
| Custom field `multiTenant` flag | Fields are always tenant-scoped | 🔁 |
| E-mail via SMTP (`SmtpEmailService`) | `MailService` (Spring Mail) for password reset; logs the link when SMTP is not configured | ✅ |
| Configuration through `APOLO_*` env variables | `OLYMPUS_*` env variables, `.env.example`, ConfigMaps/Secrets in k8s | ✅ |
| `APOLO_SECRET_KEY` / `APOLO_IV_KEY` (AES-CBC) | `OLYMPUS_ENCRYPTION_KEY` (AES-256-GCM, random IV per value) | 🔁 |
| Async executor (`SchedulerConfig`) | Virtual threads for async audit publishing | 🔁 |

## User interface

| Apolo | Olympus | Status |
|---|---|---|
| AngularJS + Bootstrap admin, responsive | React 19 + Vite + Mantine, responsive, collapsible sidebar, light/dark theme | 🔁 |
| Home page | Dashboard: greeting with last sign-in, counters, recent activity, module health | ➕ |
| Top navbar, sidebar, footer, pagination, flash messages | AppShell header/sidebar, paginated tables, notifications | ✅ |
| Error pages 401/403/404/500 | Route guards + NotFound + error boundary | ✅ |
| i18n `pt_BR` (+ `en_US`, `es_ES` in `Language`) | react-i18next: English (default) and pt-BR, language switcher, per-user locale, module namespaces | ✅ (see Spanish below) |
| — | Module registry admin, dynamic module menu and iframe host | ➕ |

## Not ported, and why

| Apolo feature | Reason |
|---|---|
| **Mandrill e-mail provider** (`MandrillEmailService`, `EmailStatusReport`) | Mandrill is a paid Mailchimp add-on and its API client is unmaintained. SMTP covers the same use (Mandrill itself speaks SMTP); a provider-specific integration fits better as a module. |
| **Spanish (`es_ES`)** | The original shipped only `pt_BR.json` translations in the web app; `es_ES` existed only as an enum value. Olympus ships complete `en` + `pt-BR`; adding `es` is a resource bundle, documented in the frontend README. |
| **Facebook app config** (`APOLO_FACEBOOK_APP_ID/SECRET`) | Read from the environment (and logged, secret included) at startup, but not used by any login flow in the original. Social login would be a new feature, out of scope. |
| **Ad slots two and three** | One configurable slot covers the layout; more slots are a UI-only change. |
| **Video converter / PDF image extractor paths** (README env vars) | Not referenced by the Java code base; documentation leftovers. |
| **Tomcat deploy scripts** (`deploy.sh`, `travis.sh`, Apache config) | Replaced by Docker images, Docker Compose and Kustomize manifests. |
| **Session `token` / `sessionId` columns, "remember me"** | Superseded by stateless JWTs and refresh tokens. |
