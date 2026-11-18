# Example Tasks module

Standalone Olympus plugin. It does **not** depend on `olympus-common`: any service that validates the platform's RS256 JWTs via JWKS can plug in the same way.

The module keeps an in-memory task list partitioned by the access token's `tenant` claim and serves:

- `GET /.well-known/module-manifest` — public manifest (`key=example`, route prefix `example`)
- `GET /whoami` — authenticated echo of `username`, `tenant`, `root` and `perms`
- `GET /tasks`, `POST /tasks`, `PATCH /tasks/{id}/toggle`, `DELETE /tasks/{id}`
- `GET /ui/index.html` — vanilla UI that speaks the host `postMessage` bridge

Permissions: `EXAMPLE_TASK_READ`, `EXAMPLE_TASK_WRITE`, `EXAMPLE_TASK_DELETE`. A token with `root: true` bypasses them.

## Run

This folder is self-contained: copy it anywhere (or into its own Git repository) and it still builds and runs.
It is its own Compose project (`olympus-example-module`), so these commands never touch the platform or other modules.

Start the Olympus platform first (`docker compose up -d --build` in the Olympus repository root — see the [root README](../../README.md#run-it-docker-the-default)); it creates the external Docker network `olympus-net` and the `auth-service` that publishes JWKS. Then, from this folder (in this repo or anywhere else):

```bash
docker compose up -d --build      # start, or update after a code change (rebuilds and recreates only this module)
docker compose logs -f            # follow logs
docker compose ps                 # status
docker compose down               # stop and remove this module only
```

From another directory: `docker compose -f /path/to/example-module/docker-compose.yml up -d --build`.

If you see `network olympus-net declared as external, but could not be found`, the platform is not running yet: start it and run the command again.

How the platform itself is started (and the full module flow) is in the [root README](../../README.md#run-it-docker-the-default).

### Access only through Olympus

The container listens on **8090** inside `olympus-net` and **publishes no host port**: `http://localhost:8090` does not answer, by design.
Screens and data are reached only through the platform: the shell (`http://localhost:3000`, iframe at `/m/example/...`) and the gateway route `/api/modules/example/**`.
The registry fetches `http://example-module:8090/.well-known/module-manifest` and probes `/actuator/health` over the Docker network; the gateway proxies to the same address.

It expects `OLYMPUS_JWKS_URI=http://auth-service:8081/.well-known/jwks.json` and `OLYMPUS_ISSUER=olympus` (both defaulted in `docker-compose.yml`).

Health (inside the network): `docker compose exec example-module curl -fsS http://localhost:8090/actuator/health/liveness` (the compose `healthcheck` runs the same command).

Debug only, **not the default**: `docker compose -f docker-compose.yml -f docker-compose.debug.yml up -d` publishes `127.0.0.1:${MODULE_HOST_PORT:-8090}`. Run `docker compose up -d --force-recreate` to go back to the isolated default.

### Data

Tasks live **in memory** (lost on restart), partitioned by the token's `tenant`. This module has no datasource, no Flyway and never touches the platform databases.
The platform stores only the registration: `registry-service` writes the module row and its permission catalog in `olympus_registry` (`module`, `module_permission`), and `auth-service` keeps permission grants to groups/users in `olympus_auth`.
A real module that needs persistence brings **its own database** (its own container in this compose, database-per-service, [ADR 0006](../../docs/adr/0006-database-per-service.md)) and must **not** create tables or run migrations in any `olympus_*` database.

While this module is stopped, only `/api/modules/example/**` fails (`503` problem JSON from the gateway), the registry shows it `DOWN`, and its page shows "Module offline". The rest of Olympus keeps working, and the module is back as soon as the container is up again.

Without Docker: `mvn verify` (Java 21) builds and tests it; no Olympus artifact is needed.

## Register it

1. Open the Olympus admin UI.
2. Go to **Modules → Register**.
3. Base URL: `http://example-module:8090` (the Docker DNS name on `olympus-net`, not `localhost`).
4. **Fetch manifest**, then **Save**.
5. Assign `EXAMPLE_TASK_READ`, `EXAMPLE_TASK_WRITE` and `EXAMPLE_TASK_DELETE` to a group, and put a user in that group.

The shell then shows **Tasks** and **About** under the Example Tasks module. The UI is loaded from `/api/modules/example/ui/index.html`.

## Call it through the gateway

```bash
curl -sS http://localhost:3000/api/modules/example/whoami \
  -H "Authorization: Bearer $ACCESS_TOKEN"

curl -sS http://localhost:3000/api/modules/example/tasks \
  -H "Authorization: Bearer $ACCESS_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"title":"Ship the plugin"}'
```

`POST` and `PATCH` need `EXAMPLE_TASK_WRITE`. `DELETE` needs `EXAMPLE_TASK_DELETE`. Missing or invalid tokens return RFC 7807 JSON (`401`); a valid token without the permission returns `403`.

## Copy this module

Authoring rules and a ready-to-paste AI prompt: [docs/module-authoring.md](../../docs/module-authoring.md).

The quickest way is the scaffold script in the Olympus repository, which does steps 1–3 for you:

```bash
./scripts/new-module.sh ~/code/olympus-billing billing 8091
```

By hand:

1. Copy the folder and rename the Maven `artifactId`, Java package, `server.port` and the compose `name`/service/container.
2. Change the manifest `key`, `routePrefix`, menu and permission keys. Permission keys must start with `<KEY_UPPERCASE>_` (the registry rejects anything else).
3. Point `ui.url` at `/api/modules/<routePrefix>/ui/index.html`.
4. Keep the stateless JWT resource server (JWKS + expected issuer) and the public paths `/.well-known/**`, `/ui/**` and `/actuator/health`.
   Also keep the `headers(...)` block that sends `X-Frame-Options: SAMEORIGIN` and `frame-ancestors 'self'`. Spring Security's default `DENY` stops the shell from showing the UI in its iframe.
5. Keep the UI bridge: post `{type:"olympus:ready"}` on load, accept `{type:"olympus:context"}` only from `window.parent`, and send later messages (token refresh, notify) to the origin of that context.
6. Build a new image, join `olympus-net` without publishing a host port, and register the new base URL.
