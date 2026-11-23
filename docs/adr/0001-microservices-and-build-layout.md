# ADR 0001 — Microsserviços e layout de build Maven multi-módulo

- **Status:** aceita

## Contexto

O Apolo era um monolito: um único WAR concentrava autenticação, tenants, arquivos, auditoria e UI. O Olympus precisa ser plugável: módulos de negócio independentes entram e saem em tempo de execução, e a própria plataforma deve escalar e implantar por domínio funcional.

## Decisão

- Dividir a plataforma em quatro serviços Spring Boot 3.5 / Java 21:
  - `auth-service`: identidade, tenants, branding, grupos, tokens RS256 e JWKS.
  - `registry-service`: catálogo de módulos, manifests, health checks e catálogo de permissões.
  - `core-service`: trilha de auditoria, arquivos e campos customizados.
  - `gateway`: Spring Cloud Gateway (WebFlux), ponto único de entrada das APIs.
- Compilar a plataforma a partir de um único reactor Maven (`olympus-parent` no `pom.xml` raiz):
  - `platform/olympus-common` fornece mapeamento JWT → principal, `@perm`, `InternalKeyFilter`, `ProblemAdvice` e `HttpAuditPublisher` para os serviços Spring MVC da plataforma.
  - `platform/olympus-module-sdk` possui `spring-boot-starter-parent` próprio (independente de `olympus-common`), é validado no reactor e publicado no GitHub Packages para consumo externo pelos módulos ([ADR 0011](0011-sdk-github-distribution-latest-and-semver.md)).
- Cada serviço gera seu próprio artefato e imagem Docker via `docker/service.Dockerfile` (`--build-arg SERVICE=<nome>`).
- Módulos vivem em repositórios separados fora do reactor e usam `spring-boot-starter-parent` + `olympus-module-sdk`.

## Alternativas avaliadas

| Opção | Por que não foi escolhida |
| --- | --- |
| Gradle multi-projeto | Capacidade equivalente, porém Maven alinha com o legado e com as ferramentas do time |
| Um repositório por serviço da plataforma | Alterações atômicas entre contrato e serviços exigiriam múltiplos PRs coordenados |
| Monolito modular | Simplificaria o deploy inicial, mas impediria ciclo de vida e stacks independentes para módulos |

## Consequências

- `mvn verify` na raiz compila e valida toda a plataforma (com gates JaCoCo ≥90% linhas / ≥80% branches).
- Código compartilhado permanece enxuto (sem entidades ou DTOs compartilhados entre serviços).
- Maior número de containers em runtime, mitigado por Docker Compose (local) e Kustomize (`k8s/`).
