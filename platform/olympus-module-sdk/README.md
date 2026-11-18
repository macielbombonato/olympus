# olympus-module-sdk

`net.bombonato.olympus:olympus-module-sdk` — the library every Olympus module depends on. Spring Boot
auto-configuration; no Olympus parent POM required (parent: `spring-boot-starter-parent` 3.5).
Rules and examples: [docs/module-authoring.md](../../docs/module-authoring.md). Rationale:
[ADR 0009](../../docs/adr/0009-module-sdk-db-per-module-tenant-isolation.md).

```xml
<dependency>
    <groupId>net.bombonato.olympus</groupId>
    <artifactId>olympus-module-sdk</artifactId>
    <version>1.0.0</version>
</dependency>
```

## What it gives a module

| Package | API |
|---|---|
| `sdk.security` | `OlympusPrincipal`, `CurrentUser`, `@RequiresPermission`, `@perm` bean (`has`, `any`, `root`) |
| `sdk.tenant` | `TenantContext` (`currentTenantId`, `requireTenantId`, `callAs`/`runAs` for jobs), `TenantContextFilter` |
| `sdk.persistence` | `TenantScopedEntity` (`tenant_id` + audit columns), `TenantOwned`, tenant resolver, startup verifiers |
| `sdk.manifest` | `ModuleManifest.builder(...)`, `ModuleManifestProvider`, `/.well-known/module-manifest` |
| `sdk.platform` | `PlatformClient` (`currentTenant()`, `currentUser()`) |
| `sdk.web` | `ApiProblem` (`notFound`, `badRequest`, `conflict`, `forbidden`), RFC 7807 handler |

Startup **fails** when an entity is not tenant-scoped, an endpoint outside the public paths has no permission
(or uses one the manifest does not declare), the datasource is an `olympus_*` database, or there is not exactly one
`ModuleManifestProvider`.

## Configuration (`olympus.module.*`)

| Property | Env in the example compose | Default |
|---|---|---|
| `jwks-uri` | `OLYMPUS_JWKS_URI` | `http://auth-service:8081/.well-known/jwks.json` |
| `issuer` | `OLYMPUS_ISSUER` | `olympus` |
| `audience` | — | `olympus` |
| `platform-url` | `OLYMPUS_PLATFORM_URL` | `http://auth-service:8081` |
| `platform-cache-ttl` / `platform-timeout` | — | `30s` / `3s` |
| `public-base-url` | `OLYMPUS_MODULE_BASE_URL` | `spring.application.name`, else `HOSTNAME`, + `server.port` |

## Build and publish

```bash
mvn -f platform/olympus-module-sdk install   # local ~/.m2 (also built by the root reactor)
mvn -f platform/olympus-module-sdk deploy    # GitHub Packages; needs <server id="github"> with a token in ~/.m2/settings.xml
```

Override the target repository with `-Dgithub.repository=<owner>/<repo>`. Bump `<version>` for every release;
changes to claims, entity columns or annotations are breaking for every module.

## Changelog

- **1.0.0** — first release: tenant-scoped JPA, `@RequiresPermission`, security auto-configuration, manifest
  endpoint, `PlatformClient`, startup verifiers and log.
