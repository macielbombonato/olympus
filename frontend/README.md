# Olympus — frontend

The admin console of Olympus, the pluggable microservices platform that replaces the legacy
AngularJS/Bootstrap **Apolo** UI. It is a single-page app served by nginx, which also proxies
`/api/**` to the Spring Cloud Gateway, so the browser only ever talks to one origin.

## Stack

| Concern | Choice |
|---|---|
| Build / dev server | Vite 8 + React 19 + TypeScript 5.9 (strict, `tsc -b`) |
| UI kit | Mantine 9 (`core`, `hooks`, `form`, `notifications`, `modals`, `dates`) + `@tabler/icons-react` |
| Routing | `react-router-dom` 7 (data router, lazy-loaded pages) |
| Server state | `@tanstack/react-query` 5 |
| HTTP | `axios` (bearer interceptor + single-flight refresh) |
| i18n | `i18next` + `react-i18next` + browser language detector, `dayjs` locales |
| Tests | `vitest` (pure helpers) |

**Why Mantine instead of MUI?** Mantine ships everything an admin console needs out of the box
(AppShell, Stepper, rich inputs, notifications, confirm modals, dates, form state)
without a CSS-in-JS runtime: styles are plain CSS with CSS variables, so light/dark switching and
per-tenant primary colors are cheap and bundles stay smaller. Its API is also less verbose than
MUI's for the dense forms this app has.

## Structure

```
src/
  api/            axios client (auth + refresh), typed endpoints per service, contract types, react-query keys
  auth/           token store, AuthProvider/useAuth, permission helpers, route guards
  components/     reusable UI: DataTable, PageHeader, PermissionPicker, CustomFieldInput, AdSlot, ...
  features/       one folder per area: auth, dashboard, users, groups, tenants, customFields, audit, modules, profile, errors
  i18n/           i18next setup + locales/<lang>/<namespace>.json
  layout/         AppShell, header controls, collapsible sidebar, tabler icon map
  modules-host/   module iframe host page, postMessage bridge, module i18n bundles
  theme.ts        Mantine theme factory (tenant palette → brand/accent colors)
  router.tsx      routes + permission guards
```

## Running

### Docker (default)

The image is built and run by the root `docker compose` setup; the SPA is available on
`http://localhost:3000`. Standalone:

```bash
docker build -t olympus/frontend ./frontend
docker run --rm -p 3000:80 -e GATEWAY_URL=http://host.docker.internal:8080 olympus/frontend
```

| Env var | Default | Notes |
|---|---|---|
| `GATEWAY_URL` | `http://gateway:8080` | nginx `proxy_pass` target for `/api/`. **No trailing slash**, the `/api` prefix must reach the gateway. |

The container listens on port 80 and exposes `GET /healthz` → `200 ok`. Hashed assets are cached
for a year, `index.html` is never cached, and the SPA locations send `nosniff`, `Referrer-Policy`,
`X-Frame-Options: SAMEORIGIN` and a CSP (`frame-src 'self'` so same-origin module UIs can be embedded;
Google Analytics/AdSense hosts are allowed for tenants that enable them).

### Hot reload against the dockerized backend

```bash
cd frontend
npm install
npm run dev            # http://localhost:5173, proxies /api → http://localhost:8080
VITE_API_PROXY=http://localhost:9090 npm run dev   # custom gateway address
```

Other scripts: `npm run build` (`tsc -b && vite build`), `npm run typecheck`, `npm run test`, `npm run preview`.

## Authentication

- The **access token** lives only in memory; the **refresh token** in `localStorage` so a reload
  resumes the session. (An httpOnly cookie is not possible because the API is purely token-based;
  the risk is mitigated by a short access TTL, refresh-token rotation and server-side reuse detection.)
- The axios interceptor adds `Authorization: Bearer …`; a 401 triggers one **single-flight**
  `POST /api/auth/refresh` (always storing the rotated refresh token) and retries the request.
  Refreshes are serialised across tabs with the Web Locks API so two tabs never replay the same token.
- A timer refreshes proactively ~60 s before `exp`; failure logs out to `/login` with a toast.
- `useAuth()` exposes `me`, `hasPermission(p)` (root ⇒ always true) and `hasAny([...])`;
  `<RequireAuth>` and `<RequirePermission perm>` guard routes (403 page when denied).

## Internationalisation

- Languages: `en` (default/fallback) and `pt-BR`. Detection order: `localStorage` (`olympus.lang`) → browser.
- Strings are split by namespace: `common`, `auth`, `users`, `groups`, `tenants`, `modules`, `audit`,
  `customFields`, `dashboard`, `profile`, `errors` — always referenced as `t('namespace:key')`.
- The language switcher updates i18next, the `dayjs` locale (relative times), Mantine dates,
  `<html lang>`, and (when signed in) saves `locale` on the user profile.

### Adding a language

1. Copy `src/i18n/locales/en/` to `src/i18n/locales/<code>/` and translate every file.
2. Import the files and add the resources in `src/i18n/index.ts`.
3. Add `{ code, label, dayjs }` to `LANGUAGES` and import the matching `dayjs/locale/<x>`.

### How modules ship translations

A module manifest may include `i18n: { "<lang>": { ...keys } }`. When `GET /api/registry/ui/modules`
loads, every bundle is registered with `i18next.addResourceBundle(lang, moduleKey, resources, true, true)`,
i.e. **the namespace is the module key**. Menu items with `labelKey: "menu.tasks"` are rendered as
`t('menu.tasks', { ns: '<moduleKey>', defaultValue: label })`. The module's own UI receives the active
`locale` through the bridge and is responsible for its internal texts.

## Module host & UI bridge

Enabled modules appear in the sidebar (built from `/api/registry/ui/modules`, already filtered by
permission) and render at `/m/<moduleKey>/<path>` inside a full-height iframe:

```
<iframe src="{uiUrl}#/{path}"
        sandbox="allow-scripts allow-same-origin allow-forms allow-popups allow-downloads">
```

```mermaid
sequenceDiagram
  participant H as Host (Olympus SPA)
  participant M as Module UI (iframe)
  M->>H: {type: "olympus:ready"}
  H->>M: {type: "olympus:context", token, user, locale, colorScheme, apiBase, path}
  M->>H: {type: "olympus:token-request"}
  H->>M: olympus:context (fresh token, refreshing first if needed)
  M->>H: {type: "olympus:navigate", path: "tasks/42"}
  M->>H: {type: "olympus:notify", level: "success", message: "Saved"}
```

- Incoming messages are accepted only when `event.source` is the iframe's `contentWindow` **and**
  `event.origin` equals the module UI origin; payloads are shape-validated (`src/modules-host/bridge.ts`).
  Outgoing messages are posted with that exact `targetOrigin`.
- `olympus:context` is re-sent after `ready`, on every token rotation, language change, theme change and
  host path change. `apiBase` is `/api/modules/<routePrefix>`.
- `olympus:navigate`: `path` is relative to the module (`tasks/42` → `/m/<key>/tasks/42`). A module may
  pass `scope: "host"` with an absolute host path (`/users`); external/protocol-relative URLs are rejected.
- A loading overlay is shown until `ready` (with a retry hint after 15 s); a friendly empty state is shown
  when the module is missing, disabled or not accessible.
- Note: `allow-same-origin` + `allow-scripts` on a same-origin UI means the sandbox is not a hard
  isolation boundary — register only trusted modules.
