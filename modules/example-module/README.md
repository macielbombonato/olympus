# Example Tasks module

Standalone Olympus plugin. It does **not** depend on `olympus-common`: any service that validates the platform's RS256 JWTs via JWKS can plug in the same way.

The module keeps an in-memory task list partitioned by the access token's `tenant` claim and serves:

- `GET /.well-known/module-manifest` — public manifest (`key=example`, route prefix `example`)
- `GET /whoami` — authenticated echo of `username`, `tenant`, `root` and `perms`
- `GET /tasks`, `POST /tasks`, `PATCH /tasks/{id}/toggle`, `DELETE /tasks/{id}`
- `GET /ui/index.html` — vanilla UI that speaks the host `postMessage` bridge

Permissions: `EXAMPLE_TASK_READ`, `EXAMPLE_TASK_WRITE`, `EXAMPLE_TASK_DELETE`. A token with `root: true` bypasses them.

## Run

Start the Olympus platform first (it creates the external Docker network `olympus-net` and the `auth-service` that publishes JWKS). From this folder:

```bash
docker compose up -d --build
```

The container listens on port **8090**. It expects `OLYMPUS_JWKS_URI=http://auth-service:8081/.well-known/jwks.json` (already set in `docker-compose.yml`) and `OLYMPUS_ISSUER=olympus`.

Health: `GET http://localhost:8090/actuator/health/liveness`.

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

1. Copy the folder and rename the Maven `artifactId`, Java package and `server.port`.
2. Change the manifest `key`, `routePrefix`, menu and permission keys. Permission keys must start with `<KEY_UPPERCASE>_` (the registry rejects anything else).
3. Point `ui.url` at `/api/modules/<routePrefix>/ui/index.html`.
4. Keep the stateless JWT resource server (JWKS + expected issuer) and the public paths `/.well-known/**`, `/ui/**` and `/actuator/health`.
   Also keep the `headers(...)` block that sends `X-Frame-Options: SAMEORIGIN` and `frame-ancestors 'self'`. Spring Security's default `DENY` stops the shell from showing the UI in its iframe.
5. Keep the UI bridge: post `{type:"olympus:ready"}` on load, accept `{type:"olympus:context"}` only from `window.parent`, and send later messages (token refresh, notify) to the origin of that context.
6. Build a new image, join `olympus-net`, and register the new base URL.
