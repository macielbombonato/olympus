# Module authoring

Short, self-contained rules for building an Olympus module. An AI agent can read only this file plus
the template [`templates/module`](../templates/module/README.md) and get a module right without exploring the rest
of the monorepo. Design rationale: [ADR 0009](adr/0009-module-sdk-db-per-module-tenant-isolation.md).

The template is not a platform service and is not run from the Olympus tree. A real module is a **separate
repository** created from it:

```bash
mvn -f platform/olympus-module-sdk install                    # once, from the Olympus root
./scripts/new-module.sh ~/code/olympus-billing billing 8091   # <dest-dir> <key> [port]
cd ~/code/olympus-billing && git init && cp .env.example .env && docker compose up -d --build
docker compose logs billing-module | grep "Register in Olympus"   # the base URL to register
```

## Non-negotiable rules

| Rule | Enforced by |
|---|---|
| **Own database.** Every module ships its own PostgreSQL service in its own `docker-compose.yml`, own named volume, on a module-private network. Flyway migrations live in the module. Module data never goes to `olympus_auth`, `olympus_registry` or `olympus_core`. | compose layout; SDK `PlatformDatabaseGuard` refuses to start against an `olympus_*` database |
| **Every business table is tenant-scoped.** Every `@Entity` extends `TenantScopedEntity` (column `tenant_id`, Hibernate `@TenantId`). Hibernate adds `tenant_id = <token tid>` to every load, query, update and delete — including `findById`. **Escape hatches: none.** No native SQL / `JdbcTemplate` without a `tenant_id` predicate (prefer not to use them at all). | SDK `TenantScopeVerifier` (startup fails on an unscoped entity); `TenantScopeListener` (rejects rows of another tenant, even loaded by native SQL) |
| **Every endpoint requires a permission** with `@RequiresPermission("<KEY>_...")` on the method or class. The only exceptions are the manifest `publicPaths` (UI assets, manifest, health). | SDK `EndpointPermissionVerifier` (startup fails listing unguarded endpoints or undeclared permissions); `RequiresPermissionInterceptor` (403 at runtime) |
| **Tenant data never crosses tenants — root included.** A root user bypasses permission checks, never tenant scoping: root sees only the tenant it is signed into and switches tenant in the shell to see another. | Hibernate tenant filter uses the token's `tid` for everyone |
| **Authenticated requests must carry a tenant.** | SDK `TenantContextFilter` (403 `Token has no tenant`) |
| **Platform data comes from the platform**, through `PlatformClient` (current tenant + current user, forwarding the caller's bearer token). No reads of platform databases, no cross-tenant listing. | API surface of `PlatformClient` |

## Other mandatory practices

- **One repository per module, one Compose project per module.** The module never lives inside the
  platform's compose; the app joins the external Docker network `olympus-net`, its database does **not**.
- **Platform starts first** (`docker compose up -d --build` in the Olympus root), then the module
  (`cp .env.example .env && docker compose up -d --build` in the module folder, any path).
- **Access only through Olympus.** The module compose publishes **no host port** (app or database). Users reach
  it through the shell (iframe) and the gateway route `/api/modules/<routePrefix>/**`. A
  `docker-compose.debug.yml` override that publishes `127.0.0.1:<port>` is allowed for debugging only.
- **The manifest is the single source** of permissions, menu, public paths, UI URL and i18n: one
  `ModuleManifestProvider` bean built with `ModuleManifest.builder(...)`. The SDK serves it at
  `/.well-known/module-manifest`; the registry imports it. Never register permissions or menus by hand.
- **i18n:** every menu label has a `labelKey` with `en` and `pt-BR` entries in the manifest; the UI follows
  the `locale` sent by the shell.
- **Tests:** manifest contract test; 401/403/2xx on business endpoints; `X-Frame-Options: SAMEORIGIN` on `/ui/**`;
  and a **cross-tenant isolation test** (tenant B cannot list, read, update or delete tenant A's rows by id —
  see `TaskTenantIsolationTest`).
- **Quality gates:** the generated `pom.xml` runs JaCoCo on `mvn verify` and fails below **90% line coverage**
  (only `*Application` excluded). `mvn -Psecurity verify` adds SpotBugs + Find Security Bugs and OWASP
  Dependency-Check (fails at CVSS ≥ 7; filters in `security/`), the same rules as the Olympus `security` profile
  ([quality-security.md](quality-security.md)).
- **No secrets in the repo**: credentials come from the module `.env` (gitignored), documented in `.env.example`
  with dev-only defaults.

## The SDK in one screen

Dependency: `net.bombonato.olympus:olympus-module-sdk` (auto-configured; no Olympus parent POM needed).

```java
@Component
class BillingManifest implements ModuleManifestProvider {
    public ModuleManifest manifest() {
        return ModuleManifest.builder("billing", "Billing", "0.1.0")
                .description("Invoices")
                .ui("receipt")                                    // -> /api/modules/billing/ui/index.html
                .menu("Invoices", "menu.invoices", "invoices", "receipt", "BILLING_INVOICE_READ")
                .permission("BILLING_INVOICE_READ", "Read invoices")
                .permission("BILLING_INVOICE_WRITE", "Create invoices")
                .i18n("en", Map.of("menu", Map.of("invoices", "Invoices")))
                .i18n("pt-BR", Map.of("menu", Map.of("invoices", "Faturas")))
                .build();                                         // validates key, prefixes, menu permissions
    }
}

@Entity class Invoice extends TenantScopedEntity { @Id @GeneratedValue UUID id; String number; }

@RestController @RequiresPermission("BILLING_INVOICE_READ")
class InvoiceController {
    @GetMapping("/invoices") List<Invoice> list() { return repo.findAll(); }          // only the caller's tenant
    @PostMapping("/invoices") @RequiresPermission("BILLING_INVOICE_WRITE") Invoice create(...) { ... }
}
```

- `CurrentUser.get()` → `OlympusPrincipal` (userId, username, name, email, tenantId, tenantKey, root, permissions,
  groups, locale). Per-user scoping (e.g. "my items") is an explicit query on `createdBy`, on top of tenant scoping.
- `@PreAuthorize("@perm.has('BILLING_INVOICE_READ')")` also works; `@RequiresPermission` is the default.
- `PlatformClient.currentTenant()` / `currentUser()` → `TenantInfo` / `UserProfile` from `auth-service /me`
  (cached ~30 s per token).
- `ApiProblem.notFound(...)` etc. render RFC 7807 JSON; cross-tenant ids surface as `404`, never `403`.
- Configuration: `olympus.module.jwks-uri`, `issuer`, `platform-url`, `public-base-url`.

## Startup log

On `ApplicationReadyEvent` the SDK prints what to register:

```text
Olympus module 'billing' ready
Register in Olympus with base URL: http://billing-module:8091
Manifest: http://billing-module:8091/.well-known/module-manifest
Gateway path: /api/modules/billing/
UI: /api/modules/billing/ui/index.html
```

The base URL comes from `olympus.module.public-base-url` (`OLYMPUS_MODULE_BASE_URL` in the compose). A warning
follows if it points at `localhost`: the registry and gateway run in other containers and cannot reach it.

## AI prompt (paste into an agent)

```text
You are creating a new Olympus module. Work only inside the new module folder.

Read ONLY: docs/module-authoring.md and the generated module folder (pom.xml, docker-compose.yml, .env.example,
application.yml, db/migration, <Key>Manifest.java, task/*.java, <Key>ModuleWebTest.java,
TaskTenantIsolationTest.java, static/ui/app.js). Do not index the rest of the Olympus repository; never edit
templates/module or create the module inside the Olympus tree.

Start: from the Olympus root run `mvn -f platform/olympus-module-sdk install` once, then
`./scripts/new-module.sh <dest-dir> <key> [port]` (key ^[a-z][a-z0-9-]{1,39}$ = module key AND route prefix;
<dest-dir> outside the Olympus repo — it becomes the module's own Git repository).
Then replace the sample "tasks" domain with: <DESCRIBE YOUR DOMAIN HERE>.

Must:
- Depend on net.bombonato.olympus:olympus-module-sdk (parent stays spring-boot-starter-parent; never the
  Olympus parent or olympus-common). Do not write your own SecurityFilterChain, JWT decoding or manifest controller.
- Declare the manifest in ONE ModuleManifestProvider bean; permission keys start with <KEY_UPPERCASE>_.
- Every @Entity extends TenantScopedEntity; every table has tenant_id uuid not null + the audit columns
  (created_at, created_by, created_by_name, updated_at, updated_by) in a Flyway migration under db/migration.
  No native SQL/JdbcTemplate without a tenant_id predicate.
- Every controller method (or class) has @RequiresPermission(<declared key>); only manifest publicPaths are public.
- Keep the module's own Postgres service (<key>-db, database <key>, volume <key>-db-data) on the private
  network <key>-private; only the app joins the external olympus-net; no `ports:` anywhere.
- Credentials via .env (gitignored) with dev defaults in .env.example; never commit secrets.
- Platform data only via PlatformClient (current tenant/user). Never read olympus_* databases.
- UI under /ui/**: post {type:"olympus:ready"} to window.parent; accept {type:"olympus:context"} only from
  window.parent; call the API via the apiBase it gives (/api/modules/<routePrefix>).
- i18n: en and pt-BR for every labelKey.

Tests (mvn verify must pass): manifest contract; 401/403/2xx per endpoint; SAMEORIGIN on /ui/**; a cross-tenant
isolation test proving tenant B (and root signed into B) cannot list, read, update or delete tenant A's rows by id.
Keep line coverage >= 90% (JaCoCo gate in pom.xml; never lower coverage.line.minimum). Before handing over, run
`mvn -Psecurity verify` (SpotBugs/FindSecBugs + Dependency-Check) and fix findings; suppress only with a reason.

Register: `docker compose logs <key>-module | grep "Register in Olympus"` → Olympus UI → Modules → Register
module → that base URL (http://<key>-module:<port>, never localhost) → Fetch manifest → Save → grant <KEY>_*
permissions to a group.
```
