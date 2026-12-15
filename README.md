# Olympus

Olympus é uma plataforma plugável de microsserviços construída em Java 21 e Spring Boot 3.5: gestão de usuários, *tenants* (multi-tenancy), grupos de permissão, trilha de auditoria, armazenamento de arquivos, campos customizados e um **registro dinâmico de módulos**. Qualquer serviço HTTP compatível com o contrato da plataforma (JWKS + manifest) pode ser acoplado em tempo de execução com suas próprias rotas, permissões, itens de menu, internacionalização e interface web.

O projeto é a reescrita completa do monolito Java [Apolo](https://github.com/macielbombonato/apolo) (Spring MVC + AngularJS), mantendo paridade funcional (veja [docs/feature-parity.md](docs/feature-parity.md)) em uma arquitetura modular executada por padrão via **Docker Compose**.

---

## Mapa de arquitetura da aplicação

```mermaid
flowchart LR
  browser([Navegador]) --> fe["frontend<br/>nginx + React 19 / Mantine<br/>host :3000 -> container :8080"]
  fe -- "/api/*" --> gw["gateway<br/>Spring Cloud Gateway (WebFlux)<br/>host :8088 -> container :8080"]
  gw -- "/api/auth/**" --> auth["auth-service :8081<br/>usuários · grupos · tenants · branding<br/>JWT RS256 · JWKS"]
  gw -- "/api/registry/**" --> reg["registry-service :8082<br/>catálogo de módulos · manifests<br/>health checks · permissões"]
  gw -- "/api/core/**" --> core["core-service :8083<br/>auditoria · arquivos · campos customizados"]
  gw -- "/api/modules/&lt;prefix&gt;/**<br/>(rotas dinâmicas)" --> mod["módulo independente<br/>ex.: billing-module :8091<br/>(sem porta no host)"]

  gw -. "poll /internal/routes (10s)" .-> reg
  reg -. "GET /.well-known/module-manifest<br/>+ health checks (30s)" .-> mod
  auth & reg -. "eventos de auditoria" .-> core
  gw & reg & core & mod -. "chaves públicas JWKS" .-> auth

  auth --> pg[(PostgreSQL 17 :5434<br/>olympus_auth · olympus_registry · olympus_core)]
  reg --> pg
  core --> pg
  mod --> mdb[(PostgreSQL 17 privado do módulo<br/>rede &lt;key&gt;-private)]
```

### Componentes, portas e bancos de dados

| Componente | Tecnologia | Porta container / host | Banco de dados | Rede Docker |
| --- | --- | --- | --- | --- |
| `frontend` | React 19, Vite 8, TypeScript 5.9, Mantine 9, react-i18next (nginx sem root) | `8080` / **`3000`** | — | `olympus-net` |
| `gateway` | Spring Cloud Gateway (WebFlux) | `8080` / **`8088`** | — | `olympus-net` |
| `auth-service` | Spring Boot 3.5, Spring Security, Nimbus JOSE, Flyway | `8081` / — | `olympus_auth` | `olympus-net` |
| `registry-service` | Spring Boot 3.5, JPA, Flyway | `8082` / — | `olympus_registry` | `olympus-net` |
| `core-service` | Spring Boot 3.5, JPA, Flyway | `8083` / — | `olympus_core` | `olympus-net` |
| `postgres` | PostgreSQL 17 (`postgres:17-alpine`) | `5432` / **`5434`** | Instância compartilhada (3 bancos isolados) | `olympus-net` |
| Módulos externos (repositório próprio) | Spring Boot 3.5 + `olympus-module-sdk` (ou qualquer stack HTTP) | `8090+` / — *(apenas via gateway)* | `<key>-db` exclusivo (`postgres:17.12-alpine`) | App em `olympus-net` + `<key>-private`; banco apenas em `<key>-private` |
| SonarQube (opcional) | SonarQube Community + Postgres 17 | `9000` / **`SONAR_HOST_PORT`** (padrão `9000`; ex.: `9001`) | `sonar-db` exclusivo | `olympus-sonar` *(isolada)* |

> **Observação sobre a porta `8088` do gateway:** a porta `8080` do host é reservada para outras ferramentas locais (como o Vibe Manager), portanto o gateway da plataforma publica `8088` no host e a política de IaC (`quality/security/scan-iac.sh`) bloqueia Compose que publique `8080` no host.

---

## Estrutura de dependências e build

```mermaid
flowchart TB
  subgraph GH["GitHub Packages (maven.pkg.github.com/macielbombonato/olympus)"]
    SDK_LATEST["olympus-module-sdk<br/>versão: latest (atualizada a cada push na main)"]
    SDK_VER["olympus-module-sdk<br/>versão imutável: X.Y.Z (SemVer)"]
  end

  subgraph REACTOR["Reactor Maven do repositório olympus (pom.xml)"]
    PARENT["olympus-parent (Spring Boot 3.5.16)"]
    COMMON["platform/olympus-common<br/>JWT plataforma · X-Internal-Key · AuditClient · ProblemAdvice"]
    SDK["platform/olympus-module-sdk<br/>pai próprio spring-boot-starter-parent · compilado aqui e publicado no GitHub"]
    AUTH["services/auth-service"]
    REG["services/registry-service"]
    CORE["services/core-service"]
    GW["services/gateway<br/>(WebFlux puro, sem olympus-common)"]
    COV["coverage (agregado JaCoCo)"]
  end

  subgraph MOD["Repositório independente de cada módulo (ex.: olympus-billing)"]
    MOD_APP["&lt;key&gt;-module<br/>pai spring-boot-starter-parent"]
    MOD_DB[("&lt;key&gt;-db")]
  end

  PARENT --> COMMON & AUTH & REG & CORE & GW & COV
  COMMON --> AUTH & REG & CORE
  SDK -. "publish-sdk.yml" .-> SDK_LATEST & SDK_VER
  SDK_LATEST -. "padrão em templates/module/pom.xml" .-> MOD_APP
  SDK_VER -. "fixação opcional (-Dolympus.sdk.version=X.Y.Z)" .-> MOD_APP
  MOD_APP --> MOD_DB
```

| Camada | Artefato / Módulo | O que compartilha | O que **não** compartilha |
| --- | --- | --- | --- |
| Plataforma | `platform/olympus-common` | JWT converter, `@perm`, `InternalKeyFilter`, `HttpAuditPublisher`, `ProblemAdvice` | Não é usado por módulos externos nem pelo `gateway` reativo |
| Módulos | `platform/olympus-module-sdk` | Auto-configuração Security/JWKS, `TenantScopedEntity`, `@RequiresPermission`, `ModuleManifest`, `ModuleAuditRecorder`, `PlatformClient`, `PageResponse`, `sdk.testing.*` | Não tem `InternalKeyFilter` nem depende de `olympus-common` |
| Serviços | `auth-service`, `registry-service`, `core-service`, `gateway` | Comunicação HTTP via `X-Internal-Key` e eventos de auditoria | Sem FK entre bancos; sem DTOs compartilhados |
| Frontend | `frontend/` | SPA única, ponte `postMessage` para iframes, i18n (`en`, `pt-BR`) | Não acopla build com os módulos (ADR 0003) |

---

## Mapa da estrutura de pastas

```text
olympus/
├── pom.xml                           Reactor Maven raiz (olympus-parent, gates JaCoCo >=90%/80%, perfis security e quality)
├── docker-compose.yml                Stack principal da plataforma e rede externa olympus-net
├── .env.example                      Modelo de variáveis de ambiente da plataforma (copiar para .env)
├── platform/
│   ├── olympus-common/               Biblioteca interna dos serviços Spring MVC da plataforma
│   └── olympus-module-sdk/           SDK independente consumido pelos módulos via GitHub Packages
├── services/
│   ├── auth-service/                 Identidade, tenants, branding, grupos, tokens RS256, JWKS
│   ├── registry-service/             Registro de módulos, leitura de manifests, health checks, rotas dinâmicas
│   ├── core-service/                 Auditoria, upload/download de arquivos, campos customizados por tenant
│   └── gateway/                      Spring Cloud Gateway (rotas estáticas + polling de rotas dinâmicas de módulos)
├── frontend/                         Console administrativo React 19 + Vite + TypeScript + Mantine (imagem nginx)
├── coverage/                         Módulo Maven agregador de cobertura JaCoCo de todo o reactor
├── templates/
│   └── module/                       Template completo copiado por scripts/new-module.sh (código, DB, k8s, quality, CI)
├── docker/
│   ├── service.Dockerfile            Dockerfile único parametrizado por --build-arg SERVICE=<serviço>
│   ├── postgres/init-databases.sh    Cria olympus_auth, olympus_registry e olympus_core no primeiro boot
│   └── mock-oidc/                    Mock OIDC próprio em Node (só dev, profile `mock-oidc`; modos none/okta/google) — docs/sso.md#teste-local-com-o-mock-oidc
├── docker-compose.gcp.yml            Override de produção p/ 1 VM (perfil prod, sem portas no host, Caddy HTTPS) — docs/deploy-gcp-docker.md
├── .env.gcp.example                  Modelo do .env de produção da VM (placeholders; `scripts/gcp/gen-env.sh` gera os segredos)
├── scripts/gcp/                      Deploy/rebuild em VM GCP: create-vm, up, up-modules, backup-to-gcs, secrets, gen-env
├── scripts/heroku/                   Deploy no Heroku: olympus-heroku.sh (create, config, deploy, status) — docs/deploy-heroku.md
├── deploy/heroku/                    Modelos de configuração do Heroku (heroku.env.example, config-vars.env.example)
├── k8s/                              Manifestos Kustomize (base, components/postgres, overlays/dev, overlays/prod)
├── quality/                          Ferramental de qualidade e segurança em Docker (SonarQube, SAST, DAST, IaC, SBOM)
│   └── runner/                       Imagem com todas as ferramentas + run.sh: bateria completa tendo só o Docker
├── scripts/                          Automação: new-module.sh, smoke-test.sh, verify.sh, security-check.sh, build-secure.sh, lint-shell.sh, check-prod-guards.sh (mock OIDC/issuer http:// fora de produção)
├── docs/                             Documentação técnica, guias práticos e ADRs (0001..0011)
└── .github/
    ├── workflows/                    quality-security.yml (CI da plataforma) e publish-sdk.yml (publicação do SDK)
    └── scripts/sdk-release.sh        Cálculo de SemVer (Conventional Commits) + publicação SemVer e latest
```

---

## Arquivos locais que você precisa criar ou editar

Nenhum segredo real é versionado no Git. Antes de rodar cada parte do ambiente, copie os modelos `.env.example` / `secrets.env.example` para os arquivos gitignored correspondentes:

| Arquivo a criar | Comando exato | O que preencher | Gitignored? | Quem depende dele e o que acontece se faltar |
| --- | --- | --- | --- | --- |
| **`.env`** *(raiz)* | `cp .env.example .env` | Ajuste `OLYMPUS_ROOT_PASSWORD`, `OLYMPUS_INTERNAL_KEY`, `OLYMPUS_ENCRYPTION_KEY` e portas (`OLYMPUS_GATEWAY_PORT=8088`, `OLYMPUS_HTTP_PORT=3000`, `POSTGRES_HOST_PORT=5434`); opcional `SMTP_*` e `OLYMPUS_JWT_PRIVATE_KEY`; só para teste de SSO local: `OLYMPUS_ENV=local`, `OLYMPUS_MOCK_OIDC_ENABLED`, `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER` (padrões desligados; ver [docs/sso.md](docs/sso.md#teste-local-com-o-mock-oidc)) | Sim (`.env`) | `docker-compose.yml` da raiz (`auth`, `registry`, `core`, `gateway`, `frontend`, `postgres`; mais o `mock-oidc` opcional, profile `mock-oidc`, só dev). Se faltar, o Compose aplica os defaults de dev (bloqueados com `SPRING_PROFILES_ACTIVE=prod`) |
| **`~/.m2/settings.xml`** *(ou `GITHUB_TOKEN`)* | Crie/edite `~/.m2/settings.xml` (veja [docs/adr/0011](docs/adr/0011-sdk-github-distribution-latest-and-semver.md)) | `<server><id>github</id>` com seu usuário GitHub e um PAT com escopo **`read:packages`** | Fora do repositório | Build Maven/Docker de **qualquer módulo** para baixar `olympus-module-sdk` do GitHub Packages (`latest` ou SemVer). Sem ele, o build do módulo falha ao baixar o SDK (a menos que você faça `mvn -f platform/olympus-module-sdk install` local com `-o`) |
| **`quality/sonarqube/.env`** | `cp quality/sonarqube/.env.example quality/sonarqube/.env` | Defina `SONAR_ADMIN_PASSWORD` (mín. 12 chars, maiúscula/minúscula/dígito/especial) e **`SONAR_HOST_PORT`** (padrão `9000`; **se a porta `9000` estiver ocupada na sua máquina, configure ex. `SONAR_HOST_PORT=9001`**) | Sim (`quality/**/.env`) | `quality/sonarqube/docker-compose.yml`, `bootstrap.sh` e `analyze.sh` leem automaticamente `SONAR_HOST_PORT`. Sem ele, `bootstrap.sh` falha por falta de `SONAR_ADMIN_PASSWORD` |
| **`quality/security/runtime/.env`** | `cp quality/security/runtime/.env.example quality/security/runtime/.env` | `FRONTEND_URL`, `GATEWAY_URL`, `OLYMPUS_SCAN_USER`, `OLYMPUS_SCAN_PASSWORD` | Sim (`quality/**/.env`) | `quality/security/runtime/run.sh` (headers, `api-smoke.sh`, ZAP, Nuclei, Nikto, ffuf, sqlmap). Sem ele, `run.sh` falha em `auth` / targets |
| **`k8s/overlays/dev/secrets.env`** | `cp k8s/overlays/dev/secrets.env.example k8s/overlays/dev/secrets.env` | `DB_USERNAME`, `DB_PASSWORD`, `POSTGRES_PASSWORD` (igual a `DB_PASSWORD`), `OLYMPUS_INTERNAL_KEY`, `OLYMPUS_ROOT_PASSWORD`, `OLYMPUS_ENCRYPTION_KEY` | Sim (`k8s/overlays/*/secrets.env`) | `kubectl apply -k k8s/overlays/dev`. Sem ele, o `kustomize` falha ao gerar `olympus-secrets` |
| **`k8s/overlays/prod/secrets.env` + `jwt-private-key.pem`** *(ou `k8s/overlays/cloudsql/`)* | `cp k8s/overlays/prod/secrets.env.example k8s/overlays/prod/secrets.env && openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out k8s/overlays/prod/jwt-private-key.pem` | Senhas reais de produção + chave privada RSA PKCS#8 PEM + ajustar `db-urls.yaml` (ou `CLOUD_SQL_CONNECTION_NAME` no `cloudsql`) e host em `kustomization.yaml` | Sim (`*.pem` e `secrets.env`) | `kubectl apply -k k8s/overlays/prod` (ou `cloudsql`). Obrigatório em produção para que todas as réplicas do `auth-service` assinem JWTs com a mesma chave |
| **`deploy/heroku/heroku.env`** *(+ `deploy/heroku/secrets.local.env`, gerado)* | `cp deploy/heroku/heroku.env.example deploy/heroku/heroku.env` | `APP_PREFIX` (único no Heroku), `REGION`, planos, `HEROKU_TEAM`, `PUBLIC_URL`; o `secrets.local.env` (0600) é criado pelo script com os segredos | Sim (`deploy/heroku/*.env`, exceto `*.env.example`) | `scripts/heroku/olympus-heroku.sh` ([docs/deploy-heroku.md](docs/deploy-heroku.md)). Sem `APP_PREFIX` o script para com erro; sem `secrets.local.env` ele reaproveita os segredos já configurados no Heroku ou gera novos |
| **`.env` de produção na VM (GCP)** | `./scripts/gcp/gen-env.sh` (copia `.env.gcp.example` → `.env` e gera os segredos com `openssl`) | `SITE_ADDRESS`, `OLYMPUS_PUBLIC_URL`, `POSTGRES_PASSWORD`, `OLYMPUS_INTERNAL_KEY`, `OLYMPUS_ROOT_PASSWORD`, `OLYMPUS_ENCRYPTION_KEY`, `OLYMPUS_JWT_PRIVATE_KEY`, `OLYMPUS_BACKUP_PASSWORD`; `OLYMPUS_ENV=production` já vem no modelo (nunca `local`) | Sim (`.env.*`, exceto `.env.example` e `.env.gcp.example`) | `docker compose up -d --build` com `docker-compose.gcp.yml` ([docs/deploy-gcp-docker.md](docs/deploy-gcp-docker.md)). O perfil `prod` recusa subir com segredos de desenvolvimento |
| **`.env` de cada módulo** *(repo do módulo)* | `cp .env.example .env` | `DB_PASSWORD`, `GITHUB_TOKEN` (ou `MAVEN_SETTINGS_FILE`), opcional `OLYMPUS_SDK_VERSION` (`latest` por padrão) | Sim (`.env`) | `docker compose up -d --build` do módulo; sem credencial GitHub o Docker build do módulo falha ao resolver o SDK |
| **Quality/K8s de cada módulo** *(repo do módulo)* | `cp quality/security/runtime/.env.example quality/security/runtime/.env` e `cp quality/sonarqube/.env.example quality/sonarqube/.env` | Credenciais de scan pelo gateway (`:8088`) e `SONAR_ADMIN_PASSWORD` / `SONAR_HOST_PORT` (padrão `9010`) | Sim | Scans DAST e SonarQube opcional dentro do repositório do módulo |

> **Importante:** jamais faça commit de `.env`, `secrets.env`, `*.pem`, `*.key` ou `quality/sonarqube/.token`. Todos já estão protegidos no [`.gitignore`](.gitignore) para impedir vazamento acidental em histórico Git e falhas no Gitleaks.

---

## Como executar (Docker, padrão)

Requisitos: **Docker** com **Compose v2**.

```bash
cp .env.example .env
docker compose up -d --build
```

Acesse **<http://localhost:3000>** e entre com `rootuser`. A senha inicial vem de `OLYMPUS_ROOT_PASSWORD` no `.env` (padrão de desenvolvimento: `Olympus#Dev2026`). Altere a senha na tela de **Meu perfil** após o primeiro acesso.

### Teste ponta a ponta (Smoke test)

[`scripts/smoke-test.sh`](scripts/smoke-test.sh) valida todo o fluxo pelo gateway (`http://localhost:8088`): login, JWKS, `/me`, registro de módulo, rotas dinâmicas, permissões por grupo e usuário, trava contra escalação de privilégio, rotação/detecção de reuso de refresh token, auditoria, upload de arquivo, campos customizados, bloqueio de `/internal` e smoke de segurança:

```bash
./scripts/smoke-test.sh
# Com um módulo específico rodando na rede olympus-net:
MODULE_KEY=billing MODULE_URL=http://billing-module:8091 ./scripts/smoke-test.sh
```

### Backup e restauração

Menu **Administração → Configurações** (`/settings`; o antigo `/backup` redireciona), seção **Backup e restauração**
(permissões `BACKUP_EXPORT` / `BACKUP_IMPORT`; o root sempre tem acesso). **Baixar backup** avisa que o servidor pode
ficar instável pela alta demanda e, depois da confirmação, gera e baixa um arquivo `.zip` único com **todos** os dados
da plataforma (usuários, grupos, permissões, tenants com branding, campos personalizados, módulos registrados,
auditoria, arquivos enviados e módulos que implementam o contrato), opcionalmente criptografado com senha
(AES-256-GCM). **Restaurar backup** exige upload, senha (se criptografado), **dry-run** e a frase digitada
`RESTAURAR BACKUP` — a ação não pode ser desfeita e desconecta todos. Os backups ficam no volume `backups`
(`/data/backups`). Guia completo, runbook para cluster efêmero (90 dias) e contrato dos módulos:
[**docs/backup-restore.md**](docs/backup-restore.md).

```bash
# Ciclo completo backup → restore → idempotência contra a stack local (SUBSTITUI os dados; só dev/teste)
BACKUP_SMOKE_CONFIRM=yes ./scripts/backup-smoke.sh
```

---

## Módulos independentes e criação rápida

Cada módulo é um **repositório Git próprio** fora da árvore do Olympus, com seu próprio `docker-compose.yml` e seu próprio banco PostgreSQL, conectado à rede Docker externa `olympus-net` (criada pelo Compose da plataforma). O módulo **não publica porta no host** e só é acessível pelo shell (iframe) e pela rota `/api/modules/<prefix>/**` no gateway.

O código do módulo depende apenas do artefato **`net.bombonato.olympus:olympus-module-sdk`**, publicado automaticamente no GitHub Packages a cada commit na `main` com a tag rolante **`latest`** (padrão do template) e versões imutáveis **SemVer** (`X.Y.Z`) — veja [ADR 0011](docs/adr/0011-sdk-github-distribution-latest-and-semver.md).

```bash
# 1. Gere o novo repositório do módulo (já inclui src, k8s, quality/, CI e Dockerfile)
./scripts/new-module.sh ../olympus-billing billing 8091

# 2. Configure variáveis locais e suba o módulo (com a plataforma já rodando)
cd ../olympus-billing
git init
cp .env.example .env       # preencha GITHUB_TOKEN (PAT read:packages) ou MAVEN_SETTINGS_FILE e DB_PASSWORD
docker compose up -d --build
docker compose logs billing-module | grep "Register in Olympus"
# -> Register in Olympus with base URL: http://billing-module:8091
```

Na UI do Olympus: **Módulos → Registrar módulo → informe `http://billing-module:8091` → Buscar manifest → Salvar**, e conceda as permissões `BILLING_*` a um grupo ou usuário.

Guia passo a passo completo, manutenção (atualizar SDK, Flyway, publicação, remoção), migração de módulos existentes, troubleshooting e **prompt pronto para IA**: [**docs/module-authoring.md**](docs/module-authoring.md).

---

## Build, testes e qualidade sem Docker

```bash
# Backend Java 21 (reactor completo: olympus-common, olympus-module-sdk, 4 serviços + gates JaCoCo 90% linhas / 80% branches)
mvn verify
quality/scripts/coverage-summary.sh

# Frontend React/TypeScript (typecheck, lint, vitest com gate 90%/80%, build de produção)
cd frontend && npm ci && npm run typecheck && npm run test:coverage && npm run build

# Verificação completa unificada (backend + frontend + segurança build-time rápida)
scripts/verify.sh
```

Desenvolvimento hot-reload do frontend apontando para o gateway em Docker (`:8088`):

```bash
cd frontend && VITE_API_PROXY=http://localhost:8088 npm run dev
```

### Qualidade, Segurança e SonarQube

Toda a suíte fica em [`quality/`](quality/README.md) e é detalhada em [docs/quality-security.md](docs/quality-security.md):

- **Segurança build-time (rápida — padrão em `scripts/verify.sh` e no CI):** `quality/security/build-time.sh` executa Gitleaks, Semgrep (incluindo regras Olympus), `npm audit`, Hadolint, IaC/Compose e kube-linter. Use `--heavy` para OWASP Dependency-Check, SpotBugs + FindSecBugs, scan de imagens Trivy e SBOMs CycloneDX.
- **Ambiente corporativo com EDR / CrowdStrike:** caso o antivírus/EDR bloqueie `aquasec/trivy`, execute `IAC_SKIP_TRIVY=1 quality/security/build-time.sh` (as verificações de políticas Compose continuam ativas e o Trivy completo roda no GitHub Actions).
- **SonarQube local (opcional, porta configurável):**
  ```bash
  cp quality/sonarqube/.env.example quality/sonarqube/.env   # defina SONAR_ADMIN_PASSWORD e SONAR_HOST_PORT (ex.: 9001 se 9000 estiver em uso)
  docker compose -f quality/sonarqube/docker-compose.yml up -d
  quality/sonarqube/bootstrap.sh
  quality/sonarqube/analyze.sh
  ```
- **Segurança runtime / DAST (contra o stack local rodando):**
  ```bash
  cp quality/security/runtime/.env.example quality/security/runtime/.env
  quality/security/runtime/run.sh                           # --baseline | --full | --pentest --i-own-this-target
  ```
- **Gate no Docker build (desligado por padrão):** `scripts/build-secure.sh` ou `OLYMPUS_SECURITY_SCAN=true docker compose build`.
- **Tudo isso só com o Docker instalado (quality runner):** `quality/runner/run.sh env-init && quality/runner/run.sh all` sobe a stack e o SonarQube e roda a bateria completa num container com todas as ferramentas, gerando o relatório HTML em `quality/reports/battery/` ([`quality/runner/README.md`](quality/runner/README.md)).

---

## Kubernetes

Manifestos Kustomize em [`k8s/`](k8s/README.md) com `base`, `components/postgres` (dev), `components/backup-cronjob` e overlays `dev` / `prod` / `cloudsql` (HPA, PDB, NetworkPolicies, Ingress, non-root, `readOnlyRootFilesystem`, Cloud SQL Auth Proxy opcional).

```bash
cp k8s/overlays/dev/secrets.env.example k8s/overlays/dev/secrets.env
# Edite k8s/overlays/dev/secrets.env e aplique:
kubectl apply -k k8s/overlays/dev
```

Cada módulo possui seu próprio diretório `k8s/` (gerado por `new-module.sh`) com Deployment, Service, StatefulSet PostgreSQL e NetworkPolicy isolada. Para deploy completo no **Google Kubernetes Engine (GKE)**, veja [`docs/deploy-gke.md`](docs/deploy-gke.md), [`docs/database-gcp.md`](docs/database-gcp.md) e [`docs/deploy-modules-k8s.md`](docs/deploy-modules-k8s.md).

---

## Deploy: Heroku, VM Docker ou Kubernetes?

| Cenário | Use | Guia |
| --- | --- | --- |
| Poucos usuários, ambiente recriado a cada ~90 dias, o mais simples possível | **Docker Compose em 1 VM do Compute Engine** (Caddy com HTTPS automático, backup/restore pela tela `/settings`) | [`docs/deploy-gcp-docker.md`](docs/deploy-gcp-docker.md) |
| Não quer administrar servidor nenhum (demo/POC, organização que já usa Heroku) e aceita serviços internos com URL pública, disco efêmero e custo maior | **Heroku** (1 app por serviço via Container Registry + Heroku Postgres) | [`docs/deploy-heroku.md`](docs/deploy-heroku.md) |
| Escala/HA, várias réplicas, equipe com operação de Kubernetes | **GKE** (manifestos em `k8s/`) | [`docs/deploy-gke.md`](docs/deploy-gke.md) |

---

## Índice de documentação

### Guias técnicos (`docs/`)

- [**docs/README.md**](docs/README.md) — Índice geral da documentação técnica
- [**docs/module-authoring.md**](docs/module-authoring.md) — Guia completo de criação, manutenção, migração, troubleshooting e prompt para IA
- [**docs/module-deployer.md**](docs/module-deployer.md) — Instalação e hospedagem de módulos pela interface gráfica (opt-in `docker-compose.deployer.yml`, segurança em camadas e permissão `MODULE_DEPLOY`)
- [**docs/sdk.md**](docs/sdk.md) — Guia completo da API do `olympus-module-sdk` com exemplos de código
- [**docs/api-contract.md**](docs/api-contract.md) — Contratos REST, claims JWT, `problem+json`, paginação e ponte iframe `postMessage`
- [**docs/configuration.md**](docs/configuration.md) — Referência de portas, perfis e modelos `.env`
- [**docs/environment-variables.md**](docs/environment-variables.md) — Catálogo completo de variáveis de ambiente (código real, Docker e GKE)
- [**docs/gke-readiness-report.md**](docs/gke-readiness-report.md) — Auditoria técnica de prontidão para GKE (BLOQUEANTE / ATENÇÃO / OK)
- [**docs/deploy-gke.md**](docs/deploy-gke.md) — Guia passo a passo de deploy no Google Kubernetes Engine (Console GCP + CLI + ciclo de 90 dias)
- [**docs/deploy-gcp-docker.md**](docs/deploy-gcp-docker.md) — Deploy em **1 VM do Compute Engine com Docker Compose** (Console/Cloud Shell + `gcloud`, HTTPS, módulos, backup em bucket e reconstrução a cada 90 dias)
- [**docs/deploy-heroku.md**](docs/deploy-heroku.md) — Deploy no **Heroku** (Dashboard clique a clique + CLI, Heroku Postgres, segurança, limitações, custos) e [**docs/deploy-heroku-modules.md**](docs/deploy-heroku-modules.md) para módulos
- [**docs/database-gcp.md**](docs/database-gcp.md) — Banco de dados no GCP (Postgres in-cluster vs Cloud SQL via IP privado ou Auth Proxy)
- [**docs/deploy-modules-k8s.md**](docs/deploy-modules-k8s.md) — Deploy de módulos externos no Kubernetes/GKE (com exemplo Vibe Manager e prompt para IA)
- [**docs/branding.md**](docs/branding.md) — Branding por tenant (nome, paletas claro/escuro, 24 ícones, favicon dinâmico)
- [**docs/tenants.md**](docs/tenants.md) — Hierarquia mestre/filho, tenants autorizados por usuário, status efetivo e revogação
- [**docs/sso.md**](docs/sso.md) — Login único OIDC (Google, Okta, Salesforce), provedores globais ou por tenant
- [**docs/quality-security.md**](docs/quality-security.md) — Qualidade, cobertura 90%/80%, SonarQube, scans build-time, runtime DAST e triagem
- [**docs/feature-parity.md**](docs/feature-parity.md) — Inventário de paridade funcional Apolo → Olympus
- [**docs/backup-restore.md**](docs/backup-restore.md) — Backup/restauração da plataforma, runbook de cluster efêmero e contrato de backup dos módulos

### Registros de Decisão Arquitetural (ADRs)

- [0001 — Microsserviços e layout de build Maven](docs/adr/0001-microservices-and-build-layout.md)
- [0002 — Stack do frontend (React + Vite + TypeScript + Mantine)](docs/adr/0002-frontend-stack.md)
- [0003 — UI de módulos: iframe + postMessage vs Module Federation](docs/adr/0003-module-ui-iframe-vs-module-federation.md)
- [0004 — Permissões efetivas embarcadas no JWT](docs/adr/0004-permissions-in-jwt.md)
- [0005 — Design de tokens e gestão de chaves RS256](docs/adr/0005-tokens-and-key-management.md)
- [0006 — PostgreSQL, banco por serviço e Flyway](docs/adr/0006-database-per-service.md)
- [0007 — Rotas dinâmicas no gateway a partir do registry](docs/adr/0007-dynamic-gateway-routes.md)
- [0008 — Repositórios e ciclo de vida independentes para módulos](docs/adr/0008-independent-module-repos-and-startup.md)
- [0009 — Module SDK, banco por módulo e isolamento de tenant obrigatório](docs/adr/0009-module-sdk-db-per-module-tenant-isolation.md)
- [0010 — Gates de qualidade, SonarQube e varreduras de segurança](docs/adr/0010-quality-gates-sonarqube-and-security-scanning.md)
- [0011 — Distribuição do `olympus-module-sdk` via GitHub Packages (`latest` + SemVer)](docs/adr/0011-sdk-github-distribution-latest-and-semver.md)
- [0012 — Backup e restauração lógicos da plataforma orquestrados pelo `core-service`](docs/adr/0012-platform-backup-restore.md)
- [0013 — Hierarquia de tenants (mestre/filho) e usuários com acesso a vários tenants](docs/adr/0013-tenant-hierarchy-and-multi-tenant-users.md)
- [0014 — Login único (SSO) com provedores OpenID Connect configuráveis](docs/adr/0014-sso-oidc-providers.md)

### Documentação por subpasta

- [`platform/olympus-module-sdk/README.md`](platform/olympus-module-sdk/README.md) — SDK oficial dos módulos
- [`platform/olympus-common/README.md`](platform/olympus-common/README.md) — Biblioteca compartilhada dos serviços internos da plataforma
- [`services/README.md`](services/README.md) — Visão dos 4 serviços Spring Boot (`auth`, `registry`, `core`, `gateway`)
- [`frontend/README.md`](frontend/README.md) — Console administrativo React, i18n e host de módulos
- [`templates/module/README.md`](templates/module/README.md) — Template base copiado por `scripts/new-module.sh`
- [`k8s/README.md`](k8s/README.md) — Implantação em Kubernetes com Kustomize
- [`scripts/README.md`](scripts/README.md) — Scripts utilitários na raiz (`new-module.sh`, `smoke-test.sh`, `verify.sh`, `build-secure.sh`, `lint-shell.sh`)
- [`quality/README.md`](quality/README.md) — Hub de qualidade e segurança
- [`quality/sonarqube/README.md`](quality/sonarqube/README.md) — Servidor local do SonarQube e scripts de análise
- [`quality/security/README.md`](quality/security/README.md) — Scanners build-time, perfis e hooks
- [`quality/security/runtime/README.md`](quality/security/runtime/README.md) — Testes runtime/DAST contra a pilha local
- [`quality/runner/README.md`](quality/runner/README.md) — Quality runner: bateria completa em qualquer máquina com só o Docker

---

## Licença

Apache License 2.0, assim como o projeto original Apolo (veja [LICENSE](LICENSE)).
