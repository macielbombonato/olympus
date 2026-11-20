# Example Tasks module

Olympus module built on [`olympus-module-sdk`](../../platform/olympus-module-sdk).
<!-- template-only -->
Inside the Olympus repository this folder (`templates/module`) is only the source copied by
`scripts/new-module.sh`: it is not part of the platform, not in the root Maven reactor or root compose, and is not
meant to be run from here. A real module lives in **its own Git repository**:

```bash
./scripts/new-module.sh ~/code/olympus-billing billing 8091   # from the Olympus root
```
<!-- /template-only -->

It shows the mandatory shape of every module:

- **its own PostgreSQL** (`example-db`) in its own compose, own volume, on a private network; Flyway migrations
  in `src/main/resources/db/migration`;
- **every row tenant-scoped** (`Task extends TenantScopedEntity`) — tenant B never sees, updates or deletes
  tenant A's tasks, not even by id, and neither does root while signed into B;
- **every endpoint guarded** by `@RequiresPermission`; only the manifest public paths are open.

Endpoints:

- `GET /.well-known/module-manifest` — public manifest (`key=example`, route prefix `example`), served by the SDK
  from `ExampleManifest`
- `GET /whoami` — the caller as seen by the module (`username`, `tenant`, `tenantId`, `root`, `perms`)
- `GET /context` — current tenant and user fetched from the platform via `PlatformClient`
- `GET /tasks[?mine=true]`, `POST /tasks`, `PATCH /tasks/{id}/toggle`, `DELETE /tasks/{id}`
- `GET /ui/index.html` — vanilla UI that speaks the host `postMessage` bridge

Permissions: `EXAMPLE_TASK_READ` (also `/whoami`, `/context`), `EXAMPLE_TASK_WRITE`, `EXAMPLE_TASK_DELETE`.
Root bypasses permission checks — **not** tenant scoping.

Scoping: tasks are always filtered by the token's tenant (`tid`). Inside a tenant every member with
`EXAMPLE_TASK_READ` sees all tasks; `?mine=true` narrows to the tasks the caller created (`created_by`), which
is how a module adds per-user scoping on top of tenant scoping.

## Run

Start the Olympus platform first (`docker compose up -d --build` in the Olympus root — see the
[root README](../../README.md#run-it-docker-the-default)); it creates the external network `olympus-net` and the
`auth-service` that publishes JWKS. Then, from the generated module's folder:

```bash
cp .env.example .env              # module DB credentials (dev defaults) and base URL; .env is gitignored
docker compose up -d --build      # starts example-db, then example-module (Flyway migrates on startup)
docker compose logs example-module | grep -A4 "Olympus module"
docker compose down               # stop; data stays in volume example-db-data (`down -v` deletes it)
```

Expected startup log:

```text
Olympus module 'example' ready
Register in Olympus with base URL: http://example-module:8090
Manifest: http://example-module:8090/.well-known/module-manifest
Gateway path: /api/modules/example/
UI: /api/modules/example/ui/index.html
```

If you see `network olympus-net declared as external, but could not be found`, the platform is not running yet.

### Compose layout

| Service | Networks | Host port | Storage |
|---|---|---|---|
| `example-db` (postgres:17) | `example-private` (internal) | none | volume `example-db-data` |
| `example-module` | `olympus-net` + `example-private` | none (`expose: 8090`) | — |

The database is unreachable from the platform, the gateway or other modules (not on `olympus-net`), and the
SDK's `PlatformDatabaseGuard` refuses to start if the datasource points at an `olympus_*` database.
Variables (`.env`): `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `OLYMPUS_MODULE_BASE_URL`, optional `OLYMPUS_SDK_DIR`.

### Build: where the SDK comes from

The image build needs `olympus-module-sdk` ([ADR 0009](../../docs/adr/0009-module-sdk-db-per-module-tenant-isolation.md)):

1. **From source (default)** — the compose passes the named build context `olympus-sdk`
   (`${OLYMPUS_SDK_DIR:-../../platform/olympus-module-sdk}`); the Dockerfile installs it before building the
   module. Outside this repository set `OLYMPUS_SDK_DIR=/path/to/olympus/platform/olympus-module-sdk` in `.env`.
   Plain Docker: `docker build --build-context olympus-sdk=../../platform/olympus-module-sdk -t olympus/example-module .`
2. **From GitHub Packages** — build without that context and pass a Maven `settings.xml` with a token as a
   BuildKit secret: `docker build --secret id=maven_settings,src=$HOME/.m2/settings.xml -t olympus/example-module .`

Without Docker: `mvn -f ../../platform/olympus-module-sdk install` once, then `mvn verify` here (tests use H2).

### Access only through Olympus

The container listens on **8090** inside `olympus-net` and publishes no host port: `http://localhost:8090` does
not answer, by design. Screens and data are reached only through the shell (`http://localhost:3000`, iframe at
`/m/example/...`) and the gateway route `/api/modules/example/**`.

Debug only: `docker compose -f docker-compose.yml -f docker-compose.debug.yml up -d` publishes
`127.0.0.1:${MODULE_HOST_PORT:-8090}`.

While the module is stopped only `/api/modules/example/**` fails (`503` from the gateway), the registry shows it
`DOWN` and its page shows "Module offline"; the rest of Olympus keeps working.

## Register it

1. Open the Olympus admin UI → **Modules → Register**.
2. Base URL: `http://example-module:8090` (the value from the startup log — Docker DNS, never `localhost`).
3. **Fetch manifest**, then **Save**.
4. Grant `EXAMPLE_TASK_READ`, `EXAMPLE_TASK_WRITE`, `EXAMPLE_TASK_DELETE` to a group and add a user to it.

## Call it through the gateway

```bash
curl -sS http://localhost:3000/api/modules/example/whoami -H "Authorization: Bearer $ACCESS_TOKEN"
curl -sS http://localhost:3000/api/modules/example/tasks \
  -H "Authorization: Bearer $ACCESS_TOKEN" -H "Content-Type: application/json" -d '{"title":"Ship the plugin"}'
```

`401` without/with an invalid token, `403` without the permission (or without a tenant in the token), `404` for
an id that belongs to another tenant. All errors are RFC 7807 JSON.

## Create a module from this template

Rules and a ready-to-paste AI prompt: [docs/module-authoring.md](../../docs/module-authoring.md).

```bash
./scripts/new-module.sh ~/code/olympus-billing billing 8091   # <dest-dir> <key> [port]
```

The script copies `templates/module` and renames package, classes, artifact, compose project/services,
permission prefix, port **and the database** (`billing-db`, database `billing`, volume `billing-db-data`, network
`billing-private`), and points the SDK build context at the Olympus checkout's `platform/olympus-module-sdk`.
Then `git init` the destination and keep it as its own repository.
