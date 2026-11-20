# ADR 0008 — Modules live in their own repositories and start on their own

- Status: accepted

## Context

Modules are plain HTTP services discovered through the registry ([ADR 0007](0007-dynamic-gateway-routes.md)).
Teams want to keep module source outside the Olympus repository, release modules on their own cadence, and
restart or update one module without touching the platform or the other modules.

## Decision

- **One repository per module.** A module depends on nothing in this repo except the versioned
  `olympus-module-sdk` artifact ([ADR 0009](0009-module-sdk-db-per-module-tenant-isolation.md)): its `pom.xml` uses
  `spring-boot-starter-parent` (no reactor parent / `relativePath`), it validates tokens with the platform
  JWKS, and it ships its own `Dockerfile`, `docker-compose.yml` and README. The Olympus repo keeps no running
  module: `templates/module` is the template, and `scripts/new-module.sh <dest> <key> [port]` copies it into a
  new folder (the module's own repository) and renames key, route prefix, permission prefix
  (`EXAMPLE_` → `<KEY>_`), Java package, compose project/service, database and port.
- **One Compose project per module.** The platform compose (`name: olympus`) creates the Docker network
  `olympus-net` with that fixed name. Each module compose has its own project name
  (`name: olympus-<key>-module`) and joins `olympus-net` as an **external** network, so
  `docker compose up/down` in the module folder only affects that module.
- **Reachable only through Olympus:** the module compose publishes no host port (`expose` only). The registry
  (manifest + health) and the gateway reach it at `http://<key>-module:<port>` on `olympus-net`; users reach it
  only through the shell and `/api/modules/<prefix>/**`. `docker-compose.debug.yml` is an opt-in override that
  binds `127.0.0.1:<port>` for debugging. No header-based "came from the gateway" check is added: the gateway
  sends no secret to modules today, so network isolation is the guard.
- **Startup order:** platform first (it owns `olympus-net` and `auth-service`/JWKS), then each module, in any
  order. A module started before the platform fails with "network olympus-net not found"; start the
  platform and run the module command again.
- **Registration stays explicit:** an admin registers the module base URL (`http://<key>-module:<port>`)
  under **Modules**. Self-registration on startup is not implemented (see "Next steps").
- **Kubernetes:** each module is its own Deployment + Service in the platform namespace, labelled
  `app.kubernetes.io/part-of: olympus` and `app.kubernetes.io/component: module`
  (manifests in the module's own `k8s/`, generated from `templates/module/k8s`). It is applied and rolled out on
  its own (`kubectl apply -k k8s`).

## Commands (Docker)

| Action | Platform (this repo) | A module (its own folder/repo) |
|---|---|---|
| Start / update | `docker compose up -d --build` | `docker compose up -d --build` |
| Logs | `docker compose logs -f gateway` | `docker compose logs -f` |
| Stop | `docker compose down` | `docker compose down` |
| Status | `docker compose ps` | `docker compose ps` |

A module that lives elsewhere does not need to be `cd`'d into:
`docker compose -f ~/code/olympus-billing/docker-compose.yml up -d --build`
(`--project-directory` is inferred from the file location).

There is no in-repo shortcut that runs a module inside the platform project (the former
`docker-compose.example-module.yml` was removed together with `modules/example-module`).

### One command for everything (optional)

Compose v2.20+ can `include` several projects from a file kept outside every repo, e.g. `~/olympus-dev/compose.yaml`:

```yaml
name: olympus-all
include:
  - path: ../claude/olympus/docker-compose.yml
  - path: ../code/olympus-billing/docker-compose.yml
```

Because the module files declare `olympus-net` as external, the merged project treats it as external too:
create it once with `docker network create olympus-net`, then `docker compose up -d --build`. Single
services can still be rebuilt with `docker compose up -d --build billing-module`, but `docker compose down`
in that folder stops everything it includes.

## What happens when a module is down

- **Other routes keep working.** Each module is a separate route (`module:<key>`); a failure only affects
  requests to `/api/modules/<prefix>/**`. Platform routes and other modules are untouched.
- **Gateway:** `ModuleUnavailableFilter` turns unknown host / refused connection into `503` problem JSON with
  `Retry-After: 10`, and upstream timeouts into `504`, instead of a generic 500.
- **Registry:** the health checker marks the module `DOWN` (with the error) on its next probe
  (`OLYMPUS_HEALTH_INTERVAL`, default 30 s); the Modules page shows it. The route is kept, so the module
  comes back as soon as its container is up again — no re-registration.
- **Frontend:** the module page shows a "module offline" state (with a reload button) as soon as the gateway
  answers 502/503/504 for the module UI. Menus of other modules and the native sections keep working.
- **Compose:** `restart: unless-stopped` restarts a crashed module container; nothing else is restarted.

## Next steps (not implemented)

- **Auto-registration:** a module could `POST` its base URL to the registry on startup with a per-module
  credential (not the shared internal key), turning "deploy" into "deploy + live". It needs a credential model
  and an approval step for untrusted modules, so it is deferred.
