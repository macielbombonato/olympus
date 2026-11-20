# Olympus

Olympus is a pluggable microservices platform: users, tenants, permission groups, audit trail,
files and custom fields, plus a **module registry**. Any HTTP service that publishes a manifest can
join it at runtime, with its own routes, permissions, menu and UI.

It is a from-scratch rewrite of [Apolo](https://github.com/macielbombonato/apolo), a Java monolith
with an AngularJS UI. Everything Apolo did is still here (see
[docs/feature-parity.md](docs/feature-parity.md)), now split into services you can extend without
touching the core.

## Architecture

```mermaid
flowchart LR
  browser([Browser]) --> fe["frontend<br/>nginx + React SPA<br/>:3000"]
  fe -- "/api/*" --> gw["gateway<br/>Spring Cloud Gateway<br/>:8080"]
  gw -- "/api/auth/**" --> auth["auth-service :8081<br/>users · groups · tenants<br/>JWT RS256 · JWKS"]
  gw -- "/api/registry/**" --> reg["registry-service :8082<br/>modules · manifests<br/>health · permission catalog"]
  gw -- "/api/core/**" --> core["core-service :8083<br/>audit · files · custom fields"]
  gw -- "/api/modules/&lt;prefix&gt;/**<br/>(dynamic routes)" --> mod["any module<br/>e.g. example-module :8090"]
  gw -. "poll /internal/routes" .-> reg
  reg -. "GET /.well-known/module-manifest<br/>+ health checks" .-> mod
  auth & reg -. "audit events" .-> core
  gw & core & reg & mod -. "JWKS" .-> auth
  auth --> pg[(PostgreSQL<br/>olympus_auth · olympus_registry · olympus_core)]
  reg --> pg
  core --> pg
```

| Component | Tech | Port (container / host) | Database |
|---|---|---|---|
| `frontend` | React 19, Vite, TypeScript, Mantine, react-i18next; served by nginx | 80 / **3000** | — |
| `gateway` | Spring Cloud Gateway (WebFlux) | 8080 / **8088** | — |
| `auth-service` | Spring Boot 3.5, Spring Security, Nimbus JOSE | 8081 / — | `olympus_auth` |
| `registry-service` | Spring Boot 3.5 | 8082 / — | `olympus_registry` |
| `core-service` | Spring Boot 3.5 | 8083 / — | `olympus_core` |
| `postgres` | PostgreSQL 17 | 5432 / **5434** | — |
| any module (own repo, own compose; e.g. generated from `templates/module`) | Spring Boot 3.5 + `olympus-module-sdk`, vanilla JS UI | 8090 / — (only via gateway) | its own `<key>-db` (PostgreSQL 17, private network) |

Everything runs on the Docker network **`olympus-net`**, which modules from other Compose projects can join.

## Run it (Docker, the default)

Requirements: Docker with Compose v2.

```bash
cp .env.example .env              # dev defaults; change secrets for anything shared
docker compose up -d --build      # postgres, 3 services, gateway, frontend
```

Open <http://localhost:3000> and sign in as `rootuser`. The password is `OLYMPUS_ROOT_PASSWORD`
from `.env`; the documented dev default is `Olympus#Dev2026`. The root password only seeds the
first boot: change it from the profile page afterwards.

### Modules: separate repositories, separate Compose projects

The root compose starts **only the platform** and creates the Docker network `olympus-net`. Every module
is its own Compose project (and, ideally, its own Git repository) that joins that network, so stopping or
updating one module never touches the platform or the other modules. Start the platform first, then each
module, in any order ([ADR 0008](docs/adr/0008-independent-module-repos-and-startup.md)).

```bash
# platform (this folder)
docker compose up -d --build

# a module (its own repository, e.g. created with ./scripts/new-module.sh ~/code/olympus-billing billing 8091)
cd ~/code/olympus-billing
cp .env.example .env              # once: its own DB credentials (dev defaults) and base URL
docker compose up -d --build      # start billing-db + billing-module / update after a code change
docker compose logs billing-module | grep "Register in Olympus"   # base URL to register
docker compose logs -f            # logs
docker compose ps                 # status
docker compose down               # stop only this module

# same thing without cd
docker compose -f ~/code/olympus-billing/docker-compose.yml up -d --build
```

Modules publish **no host port**: `http://localhost:8090` does not answer. Screens and data are reachable only
through Olympus (shell iframe + gateway route `/api/modules/<prefix>/**`); the registry and the gateway reach the
module at `http://<service>:<port>` on `olympus-net`. For debugging only, a module can opt in to a host port with
`docker compose -f docker-compose.yml -f docker-compose.debug.yml up -d` (binds `127.0.0.1`).

Then go to **Modules → Register module**, enter the base URL from the module's startup log (here
`http://billing-module:8091`), click **Fetch manifest** and save. The module's menu entries appear in the
sidebar within a few seconds, with no restarts.

New module in its own repository (copied from the in-repo template `templates/module`):

```bash
./scripts/new-module.sh ~/code/olympus-billing billing 8091
cd ~/code/olympus-billing && git init && cp .env.example .env && docker compose up -d --build
docker compose logs billing-module | grep "Register in Olympus"   # → http://billing-module:8091
```

**When a module is down,** only `/api/modules/<prefix>/**` fails: the gateway answers `503` (or `504` on
timeout) with problem JSON, the registry marks the module `DOWN`, and its page in the UI shows "Module
offline". Login, administration and every other module keep working, and the module is back as soon as its
container is up — no re-registration.

Shortcut (not the default): one command for platform + several module repos is a Compose `include` file
outside the repos — see [ADR 0008](docs/adr/0008-independent-module-repos-and-startup.md#one-command-for-everything-optional).

### Smoke test

[`scripts/smoke-test.sh`](scripts/smoke-test.sh) (bash, curl, jq) runs the whole flow through the gateway:

- Log in as root; check the JWKS and `/me`.
- Register a module generated from `templates/module` (key `MODULE_KEY`, default `example`), then check its health.
- Call the module through its dynamic route, with and without a token.
- Grant permissions through a group and directly on a user, and check 200/403 on both core and module endpoints.
- If no such module answers at `MODULE_URL`, the module steps are skipped (`SKIP`) and the platform checks still run.
- Confirm the privilege-escalation guard blocks granting permissions the caller doesn't hold.
- Check refresh rotation and reuse detection.
- Check audit, file upload, custom fields, and that `/internal` is blocked.

```bash
./scripts/smoke-test.sh                         # defaults: gateway http://localhost:8088,
                                                # module key example at http://example-module:8090
MODULE_KEY=billing MODULE_URL=http://billing-module:8091 ./scripts/smoke-test.sh
GATEWAY=http://localhost:8088 OLYMPUS_ROOT_PASSWORD=... ./scripts/smoke-test.sh
```

### Configuration

All settings are environment variables. [`.env.example`](.env.example) lists them, and
[docs/configuration.md](docs/configuration.md) describes each one. Secrets are never committed:

- `.env` and `k8s/**/secrets.env` are gitignored.
- With `SPRING_PROFILES_ACTIVE=prod`, `auth-service` refuses to start if the root password, encryption key, internal key or database password is missing or still a dev default.
- In production, set `OLYMPUS_JWT_PRIVATE_KEY` so every replica signs with the same key (see [ADR 0005](docs/adr/0005-tokens-and-key-management.md)).

## Build and test without Docker

```bash
mvn verify                        # Java 21: platform lib, 4 services (unit + slice tests)
cd frontend && npm ci && npm run build && npm test
```

For frontend development against a running gateway:

```bash
cd frontend && VITE_API_PROXY=http://localhost:8080 npm run dev
```

## Kubernetes

[`k8s/`](k8s/README.md) has a Kustomize base plus `dev` and `prod` overlays. They include:

- Deployments with liveness/readiness probes, resources, and non-root security contexts.
- Services, Ingress, ConfigMaps, HPAs, and a Secret generator fed from a gitignored `secrets.env` (template committed).
- An in-cluster Postgres for dev.
- Modules deploy on their own: each one is a Deployment + Service in the platform namespace, with manifests in
  the module's own `k8s/` (from `templates/module/k8s`; `kubectl apply -k k8s -n olympus-dev` in the module repo),
  see [k8s/README.md](k8s/README.md#4-add-a-module).

```bash
kubectl apply -k k8s/overlays/dev
```

## Security model

- **Tokens:**
  - Login returns a short-lived **RS256 access JWT** and an **opaque refresh token**.
  - Refresh rotates the refresh token; reusing an old one revokes the whole session family.
  - Logout revokes the family.
  - Passwords are hashed with BCrypt.
  - Public keys are served at `/api/auth/.well-known/jwks.json`.
  - No Keycloak or external IdP.
- **Permissions:**
  - Granted to **groups** or directly to **users**; the effective set is the union.
  - It is embedded in the token (`perms`) and re-resolved on every refresh ([ADR 0004](docs/adr/0004-permissions-in-jwt.md)).
  - `rootuser` and `Root Group` carry `root: true`, which bypasses every check.
  - Non-root users can only grant permissions they hold.
- **Gateway:**
  - Validates the JWT on module routes, except for the module's declared public paths.
  - Hides `/internal/**` and `/actuator/**`.
  - Service-to-service calls use `X-Internal-Key`.

## Branding

Branding belongs to the tenant: each tenant has its own application name (header, sign-in page, browser tab),
icon (header mark and favicon) and color palette, set on **Administration → Tenants → New / Edit → Branding**
(`TENANT_CREATE` / `TENANT_EDIT`). Switching tenant re-brands the shell at once; before sign-in the typed tenant key
(or the default tenant) is used. Eight palettes ship with the UI (Olympus, Forest, Sunset, Slate, Ocean, Amber, Violet,
Crimson), each with its own light and dark colors; the light/dark toggle stays a user preference.
`GET /api/auth/tenants/public/branding[?tenant=key]` is public and returns only
`{ appName, paletteId, iconId }`. Details in [docs/branding.md](docs/branding.md).

## Building a module

**Quick start:**

```bash
mvn -f platform/olympus-module-sdk install                    # once: the SDK every module depends on
./scripts/new-module.sh ~/code/olympus-billing billing 8091   # copy + rename templates/module (incl. its database)
cd ~/code/olympus-billing && git init && mvn verify           # own repository, builds on its own
cp .env.example .env && docker compose up -d --build          # billing-db + billing-module; platform must be up
docker compose logs billing-module | grep "Register in Olympus"
# Olympus UI → Modules → Register module → http://billing-module:8091 → Fetch manifest → Save
```

**Non-negotiable** (details in [docs/module-authoring.md](docs/module-authoring.md),
rationale in [ADR 0009](docs/adr/0009-module-sdk-db-per-module-tenant-isolation.md)):

- **Own database.** Every module has its own PostgreSQL service in its own compose (`<key>-db`, volume
  `<key>-db-data`, private network `<key>-private` — the database is *not* on `olympus-net`), its own Flyway
  migrations, credentials in its `.env`. Module data never goes to `olympus_*` databases (the SDK refuses to start
  against them). The platform only stores the registration (`olympus_registry`) and permission grants (`olympus_auth`).
- **Built on [`olympus-module-sdk`](platform/olympus-module-sdk/README.md).** It provides the JWT resource server,
  tenant context, manifest endpoint, problem JSON and the startup log; modules do not write their own security.
- **Every business table is tenant-scoped**: entities extend `TenantScopedEntity`; Hibernate filters every query
  and by-id load by the token's tenant. No native SQL without a tenant predicate — escape hatches: none.
- **Every endpoint requires a permission** (`@RequiresPermission("<KEY>_...")`); only the manifest public paths
  are open. Startup fails on an unguarded endpoint or an unscoped entity.
- **Tenant data never crosses tenants, root included**: root bypasses permissions, not tenant scoping; it sees
  only the tenant it is signed into.
- **Platform data** (current tenant, current user) comes from `PlatformClient`, which calls `auth-service /me`
  with the caller's token. No cross-tenant listing.
- One repository and one Compose project per module, joining `olympus-net`; no host port (access only through the
  shell and `/api/modules/<prefix>/**`); register the Docker DNS base URL printed at startup, never `localhost`.
- Tests: manifest contract, 401/403/2xx, `X-Frame-Options: SAMEORIGIN` on the UI, and a cross-tenant isolation test.

**Startup log** — the module tells you what to register:

```text
Olympus module 'billing' ready
Register in Olympus with base URL: http://billing-module:8091
Manifest: http://billing-module:8091/.well-known/module-manifest
Gateway path: /api/modules/billing/
UI: /api/modules/billing/ui/index.html
```

**Creating a module with an AI agent:** paste the prompt from
[docs/module-authoring.md](docs/module-authoring.md#ai-prompt-paste-into-an-agent). It tells the agent to read only
that file and `templates/module`, instead of exploring the whole monorepo.

### Module contract

A module is any HTTP service. It needs three things:

1. A manifest at `GET /.well-known/module-manifest`.
2. JWT validation against the platform JWKS.
3. Optionally, a UI page that speaks the iframe bridge.

**1. Manifest.** The registry reads this JSON when you register or refresh the module:

```json
{
  "key": "example",
  "name": "Example Tasks",
  "version": "1.0.0",
  "description": "Demo plugin",
  "routePrefix": "example",
  "healthPath": "/actuator/health",
  "publicPaths": ["/ui/**", "/.well-known/**", "/actuator/health"],
  "permissions": [
    { "key": "EXAMPLE_TASK_READ", "description": "Read tasks" },
    { "key": "EXAMPLE_TASK_WRITE", "description": "Create and update tasks" }
  ],
  "ui": { "url": "/api/modules/example/ui/index.html", "icon": "checklist" },
  "menu": [{ "label": "Tasks", "labelKey": "menu.tasks", "path": "tasks", "icon": "list-check", "permission": "EXAMPLE_TASK_READ" }],
  "i18n": { "en": { "menu": { "tasks": "Tasks" } }, "pt-BR": { "menu": { "tasks": "Tarefas" } } }
}
```

Permission keys must start with `<KEY>_`. The full schema is in [docs/api-contract.md](docs/api-contract.md).

**2. Authorize requests.**

- The gateway forwards `/api/modules/<routePrefix>/**` to `<baseUrl>/**` with the caller's `Authorization: Bearer <jwt>`.
- Validate the token with the JWKS (`http://auth-service:8081/.well-known/jwks.json`) and issuer `olympus`.
- Allow the request when `root == true` or `perms` contains the required key.

**3. UI (optional).**

- Serve a page at `ui.url`. The shell shows it in an iframe at `/m/<key>/<path>`.
- Allow same-origin framing: send `X-Frame-Options: SAMEORIGIN` or `frame-ancestors 'self'`.
- On load, post `{type: "olympus:ready"}` to the parent.
- The shell replies with `olympus:context`: token, user, locale, colour scheme, API base and path.
- After that, the module may send `olympus:token-request`, `olympus:navigate` and `olympus:notify`.
- [ADR 0003](docs/adr/0003-module-ui-iframe-vs-module-federation.md) explains why the UI uses iframes rather than Module Federation.

**4. Run and register.**

- Run it as its own Compose project that joins the external `olympus-net` network without publishing a host port (see `templates/module/docker-compose.yml`), or as its own Deployment + ClusterIP Service on Kubernetes.
- Register the base URL under **Modules**, then assign the module's permissions to groups or users.
- The route goes live within `OLYMPUS_ROUTES_REFRESH` (default 10 s), and the menu appears for users who hold the permissions.

[`templates/module`](templates/module/README.md) is a complete, copyable template (not a platform service).
It is a standalone Spring Boot app whose only Olympus dependency is the versioned `olympus-module-sdk`; a real
module lives in its own repository, created with `./scripts/new-module.sh <dest> <key> [port]`, which copies and
renames the template for you.

## Repository layout

```
pom.xml                    Maven reactor (olympus-parent)
platform/olympus-common    shared security/audit/problem-details auto-configuration (platform services)
platform/olympus-module-sdk  SDK for modules: tenant isolation, permissions, manifest, platform client
services/auth-service      identity, tenants, groups, tokens, JWKS
services/registry-service  module registry, manifests, health, permission catalog
services/core-service      audit trail, files, custom fields
services/gateway           Spring Cloud Gateway with dynamic module routes
frontend/                  React admin console (nginx image)
templates/module           module template copied by new-module.sh (own compose, own PostgreSQL, k8s/)
docker/                    service Dockerfile, Postgres init script
k8s/                       Kustomize base, components and overlays
scripts/smoke-test.sh      end-to-end check through the gateway
scripts/new-module.sh      scaffold a self-contained module (own repo, own compose) from templates/module
docs/                      API contract, configuration, ADRs, feature parity
```

## Documentation

- [Module authoring + AI prompt](docs/module-authoring.md) · [API contract](docs/api-contract.md) · [Configuration](docs/configuration.md) · [Feature parity with Apolo](docs/feature-parity.md)
- ADRs:
  - [0001 Microservices and build layout](docs/adr/0001-microservices-and-build-layout.md)
  - [0002 Frontend stack](docs/adr/0002-frontend-stack.md)
  - [0003 Module UI: iframe vs Module Federation](docs/adr/0003-module-ui-iframe-vs-module-federation.md)
  - [0004 Permissions in the JWT](docs/adr/0004-permissions-in-jwt.md)
  - [0005 Tokens and key management](docs/adr/0005-tokens-and-key-management.md)
  - [0006 Database per service](docs/adr/0006-database-per-service.md)
  - [0007 Dynamic gateway routes](docs/adr/0007-dynamic-gateway-routes.md)
  - [0008 Independent module repositories and startup](docs/adr/0008-independent-module-repos-and-startup.md)
  - [0009 Module SDK, database per module and tenant isolation](docs/adr/0009-module-sdk-db-per-module-tenant-isolation.md)
  - [0010 Quality gates, SonarQube and security scanning](docs/adr/0010-quality-gates-sonarqube-and-security-scanning.md)

## License

Apache License 2.0, like the original Apolo (see [LICENSE](LICENSE)).

## Tests & coverage

- Backend: `mvn verify` runs the tests and JaCoCo. A module fails the build below **90% line / 80% branch** coverage (root `pom.xml`, `coverage.line.minimum` / `coverage.branch.minimum`; the module SDK sets the same values in its own POM). Excluded from coverage: `*Application` (Spring Boot `main`) and `*Properties` (configuration holders). Reports: `<module>/target/site/jacoco/` (`index.html`, `jacoco.xml`) and the aggregate in `target/site/jacoco-aggregate/`. Use `-Djacoco.haltOnFailure=false` to see the numbers without failing.
- Frontend: `cd frontend && npm run test:coverage` (vitest + v8, thresholds 90% lines/statements/functions, 80% branches). Reports in `frontend/coverage/` (`index.html`, `lcov.info`).

## Quality & security

Tooling lives in [`quality/`](quality/README.md); commands, defaults and rules of engagement in [docs/quality-security.md](docs/quality-security.md). Everything runs in Docker with pinned images; reports go to `quality/reports/` (gitignored).

- **Build-time (on by default in `scripts/verify.sh` and CI):** `quality/security/build-time.sh` runs Gitleaks, Semgrep, npm audit, Hadolint, IaC/Compose checks and kube-linter. `--heavy` adds OWASP Dependency-Check, SpotBugs + FindSecBugs, Trivy image scan and SBOMs. Fails on HIGH+.
- **Docker build gate (off by default):** `OLYMPUS_SECURITY_SCAN=true docker compose build` or `scripts/build-secure.sh`. With the default `SECURITY_SCAN=false` the images are unchanged.
- **Run-time (running local stack only):** `quality/security/runtime/run.sh` (baseline: headers, API smoke, container hardening, passive ZAP, safe Nuclei, Nikto), `--full` (active ZAP), `--pentest --i-own-this-target` (ffuf + sqlmap).
- **SonarQube:** `docker compose -f quality/sonarqube/docker-compose.yml up -d`, then `quality/sonarqube/bootstrap.sh` and `quality/sonarqube/analyze.sh` (projects `olympus` and `olympus-frontend`, 90% coverage gate).
- **Plain Maven:** `mvn -Psecurity verify` (SpotBugs + FindSecBugs, OWASP Dependency-Check; `NVD_API_KEY` from the environment), `mvn -Pquality verify` (Checkstyle report). Skip switches: `SKIP_SECURITY=1` for the scripts, `-Dsecurity.skip=true` for the profile.
- **Hardening:** security headers at the gateway (HSTS in `prod`) and CSP in nginx, login rate limit (429 + `Retry-After`), actuator limited to `health,info`. Rationale: [ADR 0010](docs/adr/0010-quality-gates-sonarqube-and-security-scanning.md).
