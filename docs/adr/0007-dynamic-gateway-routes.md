# ADR 0007 — Dynamic gateway routes from the module registry

- Status: accepted

## Decision

- **Static platform routes:** `/api/auth/**`, `/api/registry/**` and `/api/core/**` are stripped of their prefix and sent to the matching service.
- **Module routes:**
  - The gateway polls `registry-service /internal/routes` every `OLYMPUS_ROUTES_REFRESH` (default 10 s). The call is protected by `X-Internal-Key`.
  - Each enabled module becomes a route `module:<key>`: `/api/modules/<routePrefix>/**` → `<baseUrl>/**`.
  - When the snapshot changes, the gateway publishes `RefreshRoutesEvent`, so routes apply without a restart.
  - If the registry is unreachable, the last known routes are kept.
  - `POST /gateway/routes/refresh` (internal key) forces an immediate reload.
- **Authentication at the edge:** `ModuleAuthFilter` requires a valid Olympus JWT on module routes, except for the paths the module declares public in its manifest (`publicPaths`, e.g. `/ui/**`, `/.well-known/**`). The module still authorizes with `perms`.
- **Hidden paths:** `InternalPathBlockFilter` returns 404 for `/internal/**` and `/actuator/**` behind any public route, and strips any client-supplied `X-Internal-Key`.
- **Forwarded headers:** the gateway honours `X-Forwarded-*` (`server.forward-headers-strategy=framework`), so UI calls through nginx, Vite or the Ingress count as same-origin. CORS then only applies to genuinely cross-origin callers (`OLYMPUS_CORS_ORIGINS`).

## Alternatives

- **Push** (registry → gateway webhook): faster, but needs gateway replica discovery. Polling is simple, idempotent and HA-friendly. The refresh endpoint covers "apply now".
- **Spring Cloud Gateway's actuator route API:** mutable per instance and lost on restart, while the registry is the source of truth.
- **Service discovery** (Eureka/Consul): an extra component. Kubernetes and Compose DNS already resolve `baseUrl`.

## Consequences

- Registering, enabling or disabling a module takes effect within one polling interval, with no restarts.
- The registry is not on the request path: if it goes down, traffic continues on the last snapshot.
