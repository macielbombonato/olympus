# `olympus-module-sdk`

`net.bombonato.olympus:olympus-module-sdk` é o SDK oficial obrigatório para todos os módulos do **Olympus** (Spring Boot 3.5 / Java 21, auto-configuração padrão, sem dependência do `pom.xml` pai do monorepo nem de `olympus-common`).

- **Guia detalhado com exemplos de código:** [docs/sdk.md](../../docs/sdk.md)
- **Criação e manutenção de módulos:** [docs/module-authoring.md](../../docs/module-authoring.md)
- **Decisão arquitetural de isolamento e banco próprio:** [ADR 0009](../../docs/adr/0009-module-sdk-db-per-module-tenant-isolation.md)
- **Decisão de distribuição via GitHub Packages (`latest` + SemVer):** [ADR 0011](../../docs/adr/0011-sdk-github-distribution-latest-and-semver.md)

```xml
<dependency>
    <groupId>net.bombonato.olympus</groupId>
    <artifactId>olympus-module-sdk</artifactId>
    <version>${olympus.sdk.version}</version> <!-- padrão: latest -->
</dependency>
```

## O que o SDK entrega pronto

| Pacote | APIs principais |
| --- | --- |
| `sdk.autoconfigure` | `OlympusModuleAutoConfiguration`, `OlympusModuleSecurityAutoConfiguration`, `OlympusModuleJpaAutoConfiguration`, `OlympusModuleProperties`, `ModuleStartupLogger` |
| `sdk.security` | `OlympusPrincipal`, `CurrentUser` (`get`, `find`, `has`, `hasAny`, `isRoot`), `@RequiresPermission` (suporta `any = true`), `@perm` bean SpEL |
| `sdk.tenant` | `TenantContext` (`currentTenantId`, `requireTenantId`, `currentScope`, `callAs`, `runAs`, `wrap`, `wrapSupplier`, `wrapCallable`, `propagatingExecutor`), `TenantContextFilter`, `TenantTaskDecorator` |
| `sdk.persistence` | `TenantScopedEntity` (`tenant_id` + auditoria), `TenantOwned`, `OlympusTenantIdentifierResolver`, `TenantScopeListener`, `TenantScopeVerifier`, `PlatformDatabaseGuard` |
| `sdk.manifest` | `ModuleManifest.builder(...)` (`routePrefix`, `menu`, `i18n`, `i18nMessage`, `hasPermission`, `hasI18nKey`, `capability`, `backup()`), `ModuleManifestProvider`, `/.well-known/module-manifest` |
| `sdk.backup` | `BackupServiceToken` (`require(jwt, manifest, scope)`, `SCOPE_EXPORT`, `SCOPE_IMPORT`) para os endpoints do [contrato de backup](../../docs/backup-restore.md#9-contrato-de-backup-para-módulos) |
| `sdk.audit` | `ModuleAuditRecorder`, `ModuleAuditPublisher`, `LoggingModuleAuditPublisher`, `ModuleAuditEvent` |
| `sdk.platform` | `PlatformClient` (`currentTenant()`, `currentUser()` via `auth-service /me`) |
| `sdk.web` | `ApiProblem` (`notFound`, `badRequest`, `conflict`, `forbidden`), `ModuleProblemAdvice`, `PageResponse<T>` |
| `sdk.testing` | `OlympusTestTokens` (inclui `serviceToken(moduleKey, scope)`), `PrincipalClaims`, `TenantTestSupport` |

O startup **falha automaticamente** se houver:
1. Qualquer `@Entity` que não estenda `TenantScopedEntity` / implemente `TenantOwned`;
2. Qualquer endpoint fora de `publicPaths` sem `@RequiresPermission` (ou usando permissão não declarada no manifest);
3. Um `DataSource` apontando para um banco da plataforma (`olympus_*`);
4. Ausência ou duplicidade do bean `ModuleManifestProvider`;
5. Manifest com caminhos de backup inválidos (fora de `/internal/`, com `..`, iguais ou cobertos por `publicPaths`).

## Distribuição e versões (GitHub Packages)

A cada push na branch `main` do repositório `olympus`, o workflow [`.github/workflows/publish-sdk.yml`](../../.github/workflows/publish-sdk.yml) executa [`.github/scripts/sdk-release.sh`](../../.github/scripts/sdk-release.sh) e publica:

1. Uma **versão imutável SemVer** (`X.Y.Z`) derivada via *Conventional Commits* + tag `sdk-vX.Y.Z` + GitHub Release.
2. A versão rolante **`latest`**, republicada apontando sempre para o último commit da `main`.

Comandos para build e uso local sem GitHub Packages (fallback offline/desenvolvimento):

```bash
# No repositório olympus (instala no ~/.m2 local ou .tmp/m2)
mvn -f platform/olympus-module-sdk install

# Ou com o wrapper local offline do sandbox:
bash .tmp/mvn.sh -B -o -pl platform/olympus-module-sdk install
```

Para publicar manualmente no GitHub Packages (exige `<server id="github">` em `~/.m2/settings.xml` com token `write:packages`):

```bash
mvn -f platform/olympus-module-sdk deploy
```

## Propriedades (`olympus.module.*`)

| Propriedade | Variável de ambiente | Padrão |
| --- | --- | --- |
| `jwks-uri` | `OLYMPUS_JWKS_URI` | `http://auth-service:8081/.well-known/jwks.json` |
| `issuer` | `OLYMPUS_ISSUER` | `olympus` |
| `audience` | `OLYMPUS_AUDIENCE` | `olympus` |
| `platform-url` | `OLYMPUS_PLATFORM_URL` | `http://auth-service:8081` |
| `platform-cache-ttl` / `platform-timeout` | — | `30s` / `3s` |
| `public-base-url` | `OLYMPUS_MODULE_BASE_URL` | `http://<spring.application.name>:<port>` |

## Histórico de versões

- **Próxima versão (ainda não publicada)** — Contrato de backup da plataforma: `ModuleManifest` ganha `capabilities` e `backup` (compatível com manifests antigos; builder `capability(...)`, `backup()`, `backup(export, import)` com validação), `sdk.backup.BackupServiceToken`, `OlympusTestTokens.serviceToken/serviceJwt` e a linha `Platform backup:` no log de startup.
- **1.1.0 / `latest`** — Adicionados `@RequiresPermission(any = true)`, `CurrentUser.has/hasAny/isRoot`, `TenantContext.wrap/wrapSupplier/wrapCallable/propagatingExecutor` + `TenantTaskDecorator`, `sdk.audit` (`ModuleAuditRecorder`), `PageResponse<T>`, pacotes públicos `sdk.testing.*` (`OlympusTestTokens`, `PrincipalClaims`, `TenantTestSupport`) e distribuição automática `latest` + SemVer via GitHub Packages.
- **1.0.0** — Primeira release: JPA multi-tenant (`TenantScopedEntity`), `@RequiresPermission`, auto-configuração OAuth2/JWKS, manifest, `PlatformClient`, verificadores de startup e log de registro.
