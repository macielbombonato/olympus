# `olympus-common`

Biblioteca interna compartilhada entre os microsserviços Spring MVC da plataforma (`auth-service`, `registry-service` e `core-service`). Herda o reactor `olympus-parent` (`pom.xml` da raiz) e é configurada automaticamente via `AutoConfiguration.imports`.

> **Importante:** módulos externos **não** devem depender de `olympus-common` (que carrega `X-Internal-Key`, contratos internos de plataforma e `CorePermission`). Módulos dependem exclusivamente de [`platform/olympus-module-sdk`](../olympus-module-sdk/README.md).

## O que fornece aos serviços da plataforma

| Pacote | Principais classes | Finalidade |
| --- | --- | --- |
| `common.config` | `OlympusCommonAutoConfiguration`, `OlympusSecurityAutoConfiguration`, `OlympusProperties` | Cadeia `SecurityFilterChain` stateless OAuth2/JWKS, paths públicos opcionais, headers e configuração |
| `common.security` | `OlympusPrincipal`, `OlympusAuthentication`, `OlympusClaims`, `OlympusJwtConverter`, `CurrentUser`, `PermissionChecker` (`@perm`), `InternalKeyFilter`, `CorePermission` | Decodificação JWT para principal, enum de permissões da plataforma (`CorePermission`) e autenticação de chamadas `/internal/**` via `X-Internal-Key` |
| `common.audit` | `AuditEvent`, `AuditPublisher`, `HttpAuditPublisher` | Publicação assíncrona de eventos de auditoria para `core-service /internal/audit` |
| `common.web` | `ApiException`, `ProblemAdvice`, `PageResponse<T>` | Tratamento global RFC 7807 (`problem+json`) e paginação padrão |

## Como validar isoladamente

```bash
mvn -pl platform/olympus-common verify
```

Cobertura exigida pelo reactor: **≥ 90% linhas / ≥ 80% branches**.
