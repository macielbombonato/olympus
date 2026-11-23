# Serviços da Plataforma (`services/`)

Os quatro microsserviços Java 21 / Spring Boot 3.5 que compõem o núcleo do Olympus. Todos são compilados e empacotados a partir do reactor raiz (`pom.xml`) e transformados em imagem Docker por [`docker/service.Dockerfile`](../docker/service.Dockerfile).

```mermaid
flowchart LR
  GW["gateway :8080<br/>(host :8088)"]
  AUTH["auth-service :8081<br/>olympus_auth"]
  REG["registry-service :8082<br/>olympus_registry"]
  CORE["core-service :8083<br/>olympus_core"]

  GW -- "/api/auth/**" --> AUTH
  GW -- "/api/registry/**" --> REG
  GW -- "/api/core/**" --> CORE
  GW -. "poll /internal/routes (X-Internal-Key)" .-> REG
  AUTH & REG -. "POST /internal/audit (X-Internal-Key)" .-> CORE
  GW & REG & CORE -. "JWKS (/.well-known/jwks.json)" .-> AUTH
```

## Inventário dos serviços

| Serviço | Porta interna | Banco PostgreSQL | Migrations Flyway | Responsabilidades |
| --- | --- | --- | --- | --- |
| `auth-service` | `8081` | `olympus_auth` | `V1__init.sql`, `V2__tenant_branding.sql`, `V3__tenant_icon.sql` | Usuários, grupos, permissões efetivas, tenants, branding, tokens RS256, refresh com detecção de reuso, JWKS, SMTP e rate limit de login |
| `registry-service` | `8082` | `olympus_registry` | `V1__module_registry.sql` | Cadastro de módulos, leitura de `/.well-known/module-manifest`, catálogo unificado de permissões (`core` + módulos), health checks periódicos e `/internal/routes` |
| `core-service` | `8083` | `olympus_core` | `V1__init.sql`, `V2__branding.sql`, `V3__drop_branding.sql` | Trilha de auditoria (`/audit`, `/internal/audit`), armazenamento de arquivos (`/files` em `/data/files`) e campos customizados por tenant |
| `gateway` | `8080` *(host `8088`)* | *(stateless)* | — | Spring Cloud Gateway WebFlux, rotas estáticas e dinâmicas, `ModuleAuthFilter`, `InternalPathBlockFilter`, `ModuleUnavailableFilter` e `SecurityHeadersWebFilter` |

> Apenas `auth-service`, `registry-service` e `core-service` dependem de `olympus-common`. O `gateway` é reativo (WebFlux) e valida tokens/cabeçalhos diretamente com Spring Security OAuth2 Resource Server.

## Build, testes e Docker

```bash
# Compilar e rodar testes + JaCoCo de um serviço específico (da raiz do repositório)
mvn -pl services/auth-service -am verify

# Build de imagem de um serviço individual
docker build -f docker/service.Dockerfile --build-arg SERVICE=gateway -t olympus/gateway:latest .

# Subir apenas um serviço reconstruído via Docker Compose (com .env na raiz)
docker compose up -d --build auth-service
```

Consulte todas as variáveis de ambiente aceitas por cada serviço em [`docs/configuration.md`](../docs/configuration.md) e todos os endpoints em [`docs/api-contract.md`](../docs/api-contract.md).
