# Module authoring

Short, self-contained rules for building an Olympus module. An AI agent can read only this file plus
`modules/example-module` and get a module right without exploring the rest of the monorepo.

## Mandatory practices

- **One repository per module, one Compose project per module.** The module never lives inside the
  platform's compose; it joins the external Docker network `olympus-net`.
- **Platform starts first** (`docker compose up -d --build` in the Olympus root), then the module
  (`docker compose up -d --build` in the module folder, any path).
- **Access only through Olympus.** The module compose publishes **no host port**. Users reach it through
  the shell (iframe) and the gateway route `/api/modules/<routePrefix>/**`. A `docker-compose.debug.yml`
  override that publishes `127.0.0.1:<port>` is allowed for debugging only.
- **The manifest is the single source** of permissions, menu, public paths, UI URL and i18n. The registry
  imports it; never register permissions or menus by hand or by writing to platform tables.
- **Data stays in the module.** No tables, migrations or writes in `olympus_auth`, `olympus_registry` or
  `olympus_core`. If the module persists data, it brings its own database container in its own compose
  (database per service, [ADR 0006](adr/0006-database-per-service.md)).
- **i18n:** every menu label has a `labelKey` with `en` and `pt-BR` entries in the manifest; the UI follows
  the `locale` sent by the shell.
- **Tests:** at least a contract test of `GET /.well-known/module-manifest` (every field), plus 401/403/200
  on the business endpoints and the `X-Frame-Options: SAMEORIGIN` header on `/ui/**`
  (see `ExampleModuleWebTest`).
- **No secrets in the repo**; configuration through environment variables.

## AI prompt (paste into an agent)

```text
You are creating a new Olympus module. Work only inside the new module folder.

Rules for reading:
- Do NOT read or index the whole Olympus repository. Read only docs/module-authoring.md and
  modules/example-module (its pom.xml, docker-compose.yml, docker-compose.debug.yml, application.yml,
  SecurityConfig.java, ModuleManifest.java, ExampleModuleWebTest.java, static/ui/app.js).

Start:
- Run `scripts/new-module.sh <dest-dir> <key> [port]` from the Olympus root (key matches
  ^[a-z][a-z0-9-]{1,39}$; it becomes module key AND route prefix), OR copy modules/example-module
  and rename package, artifactId, compose name/service/container, permission prefix and port.
- Then replace the sample "tasks" domain with: <DESCRIBE YOUR DOMAIN HERE>.

Contract (must keep):
- GET /.well-known/module-manifest returns JSON with exactly these fields:
  key, name, version, description, routePrefix, healthPath,
  ui {url, icon}, menu [{label, labelKey, path, icon, permission}],
  permissions [{key, description}], publicPaths [..], i18n {"en": {...}, "pt-BR": {...}}.
- Permission keys start with <KEY_UPPERCASE>_ (e.g. BILLING_INVOICE_READ); the registry rejects others.
- ui.url = /api/modules/<routePrefix>/ui/index.html. publicPaths = ["/ui/**", "/.well-known/**",
  "/actuator/health"]; everything else requires a JWT.
- Validate the JWT as a stateless resource server: JWKS http://auth-service:8081/.well-known/jwks.json,
  issuer "olympus". Allow when claim root == true or claim perms contains the required key.
  Use the claim tenant to partition data.
- UI under /ui/**: on load post {type:"olympus:ready"} to window.parent; accept {type:"olympus:context"}
  (token, user, locale, colour scheme, apiBase, path) only from window.parent; call the API through the
  apiBase it gives (/api/modules/<routePrefix>), never a host URL.
- Send X-Frame-Options: SAMEORIGIN and Content-Security-Policy: frame-ancestors 'self'.
- i18n: en and pt-BR for every labelKey.

Runtime:
- Own docker-compose.yml joining the EXTERNAL network olympus-net, with `expose` only and NO `ports`.
  Keep docker-compose.debug.yml as the only (opt-in) way to publish a host port.
- Business routes are reached only through the gateway (/api/modules/<routePrefix>/**).
- If the module persists data, add its own database service to its own compose. Never create tables or
  run migrations in olympus_auth, olympus_registry or olympus_core.

Register:
- Olympus UI → Modules → Register module → base URL http://<key>-module:<port> (Docker DNS on
  olympus-net) → Fetch manifest → Save. Then grant the <KEY>_* permissions to a group.

Do NOT:
- Make the pom inherit from the Olympus parent or depend on olympus-common (parent is
  spring-boot-starter-parent; the module builds on its own).
- Use localhost (or a host port) as the registered baseUrl.
- Commit secrets or .env files.

Done when: `mvn verify` passes (manifest contract test updated with the new fields/values, 401/403/200
tests on business endpoints, SAMEORIGIN test on /ui/**) and `docker compose config` shows no published port.
```
