# ADR 0009 — Module SDK, database per module and enforced tenant isolation

- Status: accepted
- Supersedes parts of: [ADR 0008](0008-independent-module-repos-and-startup.md) ("a module depends on nothing in
  this repo" → it depends on one versioned artifact, `olympus-module-sdk`), [ADR 0006](0006-database-per-service.md)
  ("the example module is stateless").

## Context

The reference module kept tasks in an in-memory map keyed by the `tenant` claim, and persistence was described as
optional. Every module copied ~300 lines of security, manifest and permission code from it. Nothing *enforced*
the rules that matter in a multi-tenant platform: a module could forget the tenant predicate, expose an endpoint
without a permission, or write into a platform database. Each copy was one forgotten `WHERE tenant = ?` away from
a cross-tenant leak.

## Decision

### 1. Every module owns a database

- Each module ships its own PostgreSQL service in its **own** `docker-compose.yml` (`<key>-db`, database `<key>`,
  named volume `<key>-db-data`), on a module-private `internal` network `<key>-private`. Only the module app is
  also on `olympus-net`; the database is not, and no port is published.
- Credentials come from the module `.env` (gitignored) with dev-only defaults in `.env.example`.
- Schema is owned by Flyway migrations inside the module (`ddl-auto=validate`).
- Module data never lives in `olympus_auth`, `olympus_registry` or `olympus_core`; the SDK's
  `PlatformDatabaseGuard` stops startup if the datasource catalog starts with `olympus_`.
- `scripts/new-module.sh` generates all of the above from the key. On Kubernetes the module brings a
  StatefulSet + NetworkPolicy admitting only its own pods (`k8s/examples/example-module/example-db.yaml`).

### 2. `olympus-module-sdk` enforces isolation and access control

`platform/olympus-module-sdk` (`net.bombonato.olympus:olympus-module-sdk`, own version `1.0.0`, parent
`spring-boot-starter-parent`, Spring Boot auto-configuration). It does **not** depend on `olympus-common`, which
carries the platform parent, the audit client, the internal-key filter and its own security chain — none of which
a module should get.

| Concern | Mechanism |
|---|---|
| Who is calling | `OlympusPrincipal` from the platform JWT (`sub`, `username`, `tid`, `tenant`, `root`, `perms`, ...); `CurrentUser` |
| Tenant context | `TenantContextFilter` after bearer authentication: invalid claims → 401, no `tid` → 403 |
| Tenant isolation | `TenantScopedEntity` (`@TenantId tenant_id`): Hibernate adds the tenant to every load (incl. by id), query, bulk update/delete and sets it on insert. `TenantScopeListener` re-checks on load/update/remove (catches native queries). `TenantScopeVerifier` fails startup if any entity is not tenant-scoped. Cross-tenant ids surface as 404. |
| Permissions | `@RequiresPermission` (method interceptor, 403) and `@perm` bean for SpEL. `EndpointPermissionVerifier` fails startup if a non-public endpoint has no permission or uses a key not declared in the manifest. |
| Security chain | Stateless resource server: JWKS + issuer + audience `olympus`; public paths = manifest `publicPaths`; `X-Frame-Options: SAMEORIGIN` + `frame-ancestors 'self'`; RFC 7807 errors |
| Manifest | One `ModuleManifestProvider` bean, validated by the builder, served at `/.well-known/module-manifest` |
| Platform data | `PlatformClient`: current tenant and current user via `auth-service /me`, forwarding the caller's bearer, cached ~30 s per token, rejected if the tenant differs from the token's |
| Operations | Startup log on `ApplicationReadyEvent` with the base URL to register (from `olympus.module.public-base-url`), manifest URL, gateway path and UI URL; warning on `localhost` |

**Root.** Root bypasses permission checks only. Tenant scoping always uses the token's `tid`, so root sees exactly
the tenant it is signed into and must switch tenant (`/auth/switch-tenant`, which reissues the token) to see
another. The SDK exposes no cross-tenant API; neither does `PlatformClient`.

**Escape hatches: none.** There is no "disable tenant filter" switch. Native SQL bypasses Hibernate's predicate,
so it must include `tenant_id = :tid` (the listener still rejects foreign rows that reach entities).

### 3. Distribution

| Option | How | Trade-off |
|---|---|---|
| Local install | `mvn -f platform/olympus-module-sdk install` | Simplest for `mvn verify`; per machine |
| Docker, from source (default) | named BuildKit context `olympus-sdk` (`additional_contexts` in compose, `--build-context` in `docker build`) overrides an empty `FROM scratch AS olympus-sdk` stage; the Dockerfile installs the SDK, then builds the module | No registry or credentials; the module build needs a checkout of the Olympus repo (path via `OLYMPUS_SDK_DIR`) |
| GitHub Packages | `mvn -f platform/olympus-module-sdk deploy` (`distributionManagement` id `github`, token in `~/.m2/settings.xml` or CI secret); module builds pass `settings.xml` as BuildKit secret `maven_settings` | Fully independent module repos and CI; requires a token even to read; versions must be bumped |

The SDK is in the root reactor, so `mvn verify` at the root builds and tests it with the platform. Modules pin a
released version (`olympus-module-sdk.version`).

## Consequences

- Modules lose ~300 lines of copied infrastructure and cannot start in an unsafe state (unscoped entity, unguarded
  endpoint, platform database).
- Every module now runs one more container (its database). That is the cost of real isolation and independent
  lifecycle (backup, restore, delete the module = delete its volume).
- Hibernate's `@TenantId` is a discriminator column, not schema or database per tenant: a SQL bug outside
  Hibernate could still leak. Mitigated by the listener, the "no native SQL without predicate" rule and the
  mandatory cross-tenant isolation test in every module.
- SDK changes are breaking for every module: semantic versioning and a changelog in the SDK README.
- The JWT claim names are a contract between `auth-service` (`olympus-common` `OlympusClaims`) and the SDK
  (`sdk.security.OlympusClaims`); changing one requires changing the other.
