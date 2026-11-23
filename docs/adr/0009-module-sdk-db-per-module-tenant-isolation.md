# ADR 0009 — `olympus-module-sdk`, banco por módulo e isolamento de tenant obrigatório

- **Status:** aceita (seção de distribuição atualizada pela [ADR 0011](0011-sdk-github-distribution-latest-and-semver.md))

## Contexto

Anteriormente, módulos copiavam centenas de linhas de segurança, manifest e controle de permissões sem validação estrutural no startup. Um único `WHERE tenant_id = ?` esquecido ou um endpoint aberto causaria vazamento entre tenants.

## Decisão

### 1. Cada módulo possui seu próprio banco PostgreSQL

- Cada módulo sobe seu `<key>-db` (`postgres:17.12-alpine`) em seu próprio `docker-compose.yml` sobre uma rede privada `internal: true` (`<key>-private`), com migrations Flyway exclusivas e `ddl-auto=validate`.
- O banco nunca entra na rede `olympus-net` nem expõe portas no host.
- O `PlatformDatabaseGuard` do SDK **recusa iniciar** se o `DataSource` apontar para qualquer banco `olympus_*` (`olympus_auth`, `olympus_registry`, `olympus_core`).
- Em Kubernetes, `templates/module/k8s/db.yaml` entrega StatefulSet + NetworkPolicy permitindo conexões apenas dos pods do módulo.

### 2. `olympus-module-sdk` impõe isolamento e autorização em compile/startup/runtime

| Preocupação | Mecanismo no SDK |
| --- | --- |
| Identidade | `OlympusPrincipal` e `CurrentUser` (`has`, `hasAny`, `isRoot`) a partir do JWT RS256 |
| Contexto e propagação assíncrona | `TenantContextFilter`, `TenantContext` (`callAs`, `runAs`, `wrap`, `wrapSupplier`, `wrapCallable`, `propagatingExecutor`) e `TenantTaskDecorator` automático para `@Async` |
| Isolamento de persistência | `TenantScopedEntity` (`@TenantId`), `TenantScopeListener`, `TenantScopeVerifier` (falha startup se houver `@Entity` sem escopo) |
| Permissões | `@RequiresPermission` (suporta `any = true`), `@perm` SpEL e `EndpointPermissionVerifier` (falha startup em endpoints desprotegidos ou chaves ausentes no manifest) |
| Segurança HTTP | Resource Server stateless JWKS + `publicPaths` do manifest + `X-Frame-Options: SAMEORIGIN` / `frame-ancestors 'self'` + `problem+json` + `PageResponse<T>` |
| Auditoria do módulo | `ModuleAuditRecorder` sobre `ModuleAuditPublisher` (sem expor `OLYMPUS_INTERNAL_KEY` ao módulo) |
| Dados da plataforma | `PlatformClient` (`currentTenant()`, `currentUser()`) encaminhando Bearer ao `auth-service /me` com cache de 30s |
| Testes | Pacote público `sdk.testing` (`OlympusTestTokens`, `PrincipalClaims`, `TenantTestSupport`) |

- **Sem atalhos:** `root` ignora permissões, **nunca** isolamento de tenant (`tid`). Não existe flag para desligar o filtro de tenant.

### 3. Distribuição do SDK

Conforme detalhado na [ADR 0011](0011-sdk-github-distribution-latest-and-semver.md), o SDK deixou de depender de cópia local via `--build-context` (`OLYMPUS_SDK_DIR`) e passou a ser publicado automaticamente pelo CI no **GitHub Packages** como versão rolante **`latest`** (padrão do template) e versões imutáveis **SemVer** (`X.Y.Z`). Builds Docker dos módulos recebem o token com segurança via BuildKit secret (`maven_settings` / `github_token`), mantendo `mvn -f platform/olympus-module-sdk install` como fallback de desenvolvimento offline.

## Consequências

- Módulos ficam enxutos e não conseguem subir em estado inseguro (entidade sem tenant, endpoint sem permissão, banco da plataforma).
- Quebras de contrato entre `olympus-common` (`OlympusClaims`) e o SDK exigem versionamento SemVer coerente (MAJOR quando incompatível).
