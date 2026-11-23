# Criação e manutenção de módulos Olympus

Este é o guia prático completo — do zero até o módulo aparecer no menu da plataforma e em manutenção contínua no ciclo de vida real. Um agente de IA pode ler **apenas** este arquivo (junto com [`docs/sdk.md`](sdk.md) e a pasta gerada pelo template) para construir um módulo seguro sem precisar indexar o restante do monorepo.

Decisões arquiteturais relacionadas: [ADR 0008](adr/0008-independent-module-repos-and-startup.md), [ADR 0009](adr/0009-module-sdk-db-per-module-tenant-isolation.md) e [ADR 0011](adr/0011-sdk-github-distribution-latest-and-semver.md).

---

## Arquitetura do ciclo de criação e execução

```mermaid
flowchart LR
  GEN["1. Gerar repo<br/>./scripts/new-module.sh ../olympus-billing billing 8091"]
  CFG["2. Configurar segredos locais<br/>cp .env.example .env (GITHUB_TOKEN + DB_PASSWORD)"]
  SDK["GitHub Packages<br/>olympus-module-sdk:latest"]
  UP["3. Subir módulo (Docker)<br/>docker compose up -d --build"]
  REG["4. Registrar na UI<br/>http://billing-module:8091"]
  PERM["5. Conceder permissões<br/>BILLING_* -> Grupo/Usuário"]
  MENU["6. Módulo ativo no menu e /api/modules/billing/**"]

  GEN --> CFG --> UP
  SDK -. "BuildKit secret no docker build" .-> UP
  UP --> REG --> PERM --> MENU
```

---

## Regras inegociáveis (enforced no startup pelo SDK)

| Regra | Como o `olympus-module-sdk` garante |
| --- | --- |
| **Banco de dados próprio e isolado** | Cada módulo sobe seu `<key>-db` PostgreSQL em rede privada (`<key>-private`), nunca em `olympus-net`. `PlatformDatabaseGuard` aborta o startup se o datasource apontar para qualquer banco `olympus_*` |
| **Todas as entidades isoladas por tenant** | Toda `@Entity` deve estender `TenantScopedEntity` (`tenant_id` + `@TenantId`). `TenantScopeVerifier` falha o startup se houver entidade sem escopo de tenant; `TenantScopeListener` bloqueia acessos cruzados |
| **Nenhum SQL nativo sem `tenant_id`** | Preferir sempre JPA/Spring Data. Qualquer query nativa ou `JdbcTemplate` deve filtrar explicitamente `tenant_id = :tid` |
| **Todo endpoint exige permissão** | `@RequiresPermission("<KEY>_...")` na classe ou método (suporta `any = true` para OR). `EndpointPermissionVerifier` falha o startup se algum endpoint fora de `publicPaths` estiver aberto ou usar chave ausente do manifest |
| **Tenant não cruza — nem para `rootuser`** | `rootuser` ignora verificação de permissão, **nunca** isolamento de tenant: enxerga exclusivamente o tenant da sessão atual |
| **Requisição autenticada sempre tem `tid`** | `TenantContextFilter` retorna `403` se o JWT não possuir claim de tenant |
| **Dados da plataforma somente via `PlatformClient`** | Leitura de tenant/usuário logado apenas pelo `PlatformClient` (encaminhando o Bearer token ao `auth-service /me`) |
| **Sem porta publicada no host** | Acesso em runtime exclusivamente via gateway (`:8088`) e iframe da UI; `docker-compose.debug.yml` só para depuração pontual em `127.0.0.1` |

---

## Passo a passo do zero até aparecer no menu (à prova de erro)

### Pré-requisitos obrigatórios

1. A plataforma Olympus rodando com Docker na raiz de `olympus` (cria a rede externa `olympus-net`):
   ```bash
   cp .env.example .env    # se ainda não tiver
   docker compose up -d --build
   ```
2. Um **Personal Access Token (PAT)** do GitHub com escopo **`read:packages`** (para baixar `net.bombonato.olympus:olympus-module-sdk` do GitHub Packages — necessário mesmo que o repositório seja público). Veja detalhes em [ADR 0011](adr/0011-sdk-github-distribution-latest-and-semver.md).

### Passo 1 — Gerar o repositório independente do módulo

Execute na raiz do repositório `olympus`:

```bash
./scripts/new-module.sh ../olympus-billing billing 8091
```

Sintaxe completa do gerador:

```bash
./scripts/new-module.sh <dir-destino> <key> [porta] [route-prefix]
```

| Parâmetro | Regra / Padrão | Exemplo |
| --- | --- | --- |
| `<dir-destino>` | Sempre **fora** da árvore do `olympus` (será o repositório Git próprio do módulo) | `../olympus-billing` |
| `<key>` | `^[a-z][a-z0-9-]{1,39}$` — chave única e prefixo de permissões (`BILLING_*`) | `billing` |
| `[porta]` | Opcional (padrão `8090`, única dentro do cluster/compose) | `8091` |
| `[route-prefix]` | Opcional (padrão igual à `<key>`) | `fat` |

O gerador copia `templates/module` completo: aplicação Spring Boot 3.5, Flyway, testes com `sdk.testing.*`, `Dockerfile` com BuildKit secrets, `docker-compose.yml`, `docker-compose.debug.yml`, `k8s/`, `scripts/`, pasta **`quality/`** completa (JaCoCo ≥90%/80%, Checkstyle, Gitleaks, Semgrep, Hadolint, IaC/kube-linter, Dependency-Check, OSV, SpotBugs, Trivy, SBOM, DAST/runtime e SonarQube opcional) e workflow `.github/workflows/module-ci.yml`.

### Passo 2 — Configurar credenciais locais (`.env` e Maven)

Entre na pasta do novo módulo e crie o `.env`:

```bash
cd ../olympus-billing
git init
cp .env.example .env
```

Edite `.env` (gitignored) e preencha:

```dotenv
DB_PASSWORD=billing-dev-password-troque
GITHUB_ACTOR=seu-usuario-github
GITHUB_TOKEN=ghp_seu_token_com_read_packages
```

*(Alternativamente, se preferir usar `~/.m2/settings.xml` com `<server><id>github</id>`, configure `MAVEN_SETTINGS_FILE=~/.m2/settings.xml` no `.env`.)*

### Passo 3 — Validar antes de subir (testes, cobertura e lint)

Para rodar os testes locais e garantir o gate de cobertura **≥ 90% linhas / ≥ 80% branches**:

```bash
# Se o token está em ~/.m2/settings.xml:
scripts/verify.sh

# Ou apenas testes + cobertura offline usando o SDK já instalado localmente no ~/.m2:
SKIP_SECURITY=1 scripts/verify.sh
```

> Se o antivírus/EDR corporativo bloquear `aquasec/trivy`, use `IAC_SKIP_TRIVY=1 scripts/verify.sh`.

### Passo 4 — Subir com Docker Compose próprio

```bash
docker compose up -d --build
```

Verifique o log de startup para obter a URL exata de registro na plataforma:

```bash
docker compose logs billing-module | grep "Register in Olympus"
```

Saída esperada:

```text
Olympus module 'billing' ready
Register in Olympus with base URL: http://billing-module:8091
Manifest: http://billing-module:8091/.well-known/module-manifest
Gateway path: /api/modules/billing/
UI: /api/modules/billing/ui/index.html
```

> **Nunca use `http://localhost:8091` no registro**: o `registry-service` e o `gateway` rodam dentro de containers na rede `olympus-net` e acessam o módulo pelo nome DNS do serviço Docker (`http://billing-module:8091`).

### Passo 5 — Registrar na UI administrativa do Olympus

1. Acesse **<http://localhost:3000>** e faça login como `rootuser` (ou usuário com `MODULE_MANAGE`).
2. No menu lateral, vá em **Módulos → Registrar módulo**.
3. No campo **URL Base**, cole `http://billing-module:8091`.
4. Clique em **Buscar manifest** — os campos de nome, versão, permissões, prefixo de rota, menus e i18n serão preenchidos automaticamente.
5. Confirme que **Habilitado** está marcado e clique em **Salvar**.
6. Clique no botão de verificação de saúde (**Health check**) e confirme status **`UP`**.

### Passo 6 — Conceder permissões e ver o módulo no menu

- Para `rootuser` / membros de um grupo `root`, o menu do módulo aparece automaticamente na barra lateral em até `10s` (`OLYMPUS_ROUTES_REFRESH`).
- Para usuários comuns:
  1. Acesse **Administração → Grupos** (ou **Usuários → Editar**).
  2. Marque as permissões do módulo (ex.: `BILLING_TASK_READ`, `BILLING_TASK_WRITE`).
  3. Faça logout e login novamente (ou aguarde a renovação automática do token JWT).
  4. Clique no item do menu do módulo: o console abrirá `/m/billing/...` carregando o iframe via `/api/modules/billing/ui/index.html`.

---

## Manutenção contínua do módulo

### 1. Atualizar a versão do `olympus-module-sdk`

O template usa **`<olympus.sdk.version>latest</olympus.sdk.version>`** por padrão:

- **Receber a versão mais recente (`latest`) no Docker:**
  ```bash
  docker compose build --no-cache billing-module
  docker compose up -d billing-module
  ```
  *(O `Dockerfile` do template já limpa `/root/.m2/.../olympus-module-sdk/latest` antes do build quando `OLYMPUS_SDK_VERSION=latest`, garantindo download fresco mesmo com cache Maven).*
- **Receber `latest` no Maven local (`mvn verify`):**
  ```bash
  rm -rf ~/.m2/repository/net/bombonato/olympus/olympus-module-sdk/latest
  mvn -U verify
  ```
- **Fixar uma versão SemVer imutável (recomendado para branches de release/produção):**
  1. Edite `pom.xml` (`<olympus.sdk.version>1.1.0</olympus.sdk.version>`) **ou** defina `OLYMPUS_SDK_VERSION=1.1.0` no `.env`.
  2. Rode `mvn verify` para garantir compatibilidade com eventuais mudanças de API.

### 2. Evoluir o schema do banco com migrations Flyway

O módulo usa `spring.jpa.hibernate.ddl-auto=validate`: o Hibernate **nunca** cria nem altera tabelas automaticamente.

1. Crie `src/main/resources/db/migration/V2__<descricao>.sql`.
2. Toda tabela nova de negócio precisa de `tenant_id UUID NOT NULL` + índice começando por `tenant_id` + colunas de auditoria (`created_at`, `created_by`, `created_by_name`, `updated_at`, `updated_by`).
3. Nunca edite uma migration `V1__...` já aplicada em outro ambiente — crie sempre uma versão `V2__`, `V3__`, etc.
4. Teste a migration rodando `mvn verify` (os testes usam H2 em modo PostgreSQL e validam `ddl-auto=validate` no boot).

### 3. Versionar o módulo e atualizar o manifest

1. Incremente `<version>` no `pom.xml` e a string de versão no `ModuleManifest.builder(key, name, version)` (ou injete via `@Value("${project.version:...}")`).
2. Sempre que adicionar permissões, novos itens de menu ou chaves i18n no manifest:
   - Suba a nova versão do container do módulo (`docker compose up -d --build`).
   - Na UI do Olympus em **Módulos**, clique em **Atualizar manifest** (ou chame `POST /api/registry/modules/{id}/refresh-manifest`) para importar as novas permissões e menus sem precisar apagar e recriar o módulo.

### 4. Publicar a imagem em registry / Kubernetes

```bash
# Build com secret via ~/.m2/settings.xml (nunca use ARG/ENV para token!)
docker build \
  --secret id=maven_settings,src="$HOME/.m2/settings.xml" \
  --build-arg OLYMPUS_SDK_VERSION=1.1.0 \
  -t ghcr.io/seu-org/olympus-billing:1.1.0 .

docker push ghcr.io/seu-org/olympus-billing:1.1.0

# Atualizar kustomization e aplicar
cd k8s && kustomize edit set image olympus/billing-module=ghcr.io/seu-org/olympus-billing:1.1.0
kubectl apply -k . -n olympus
```

### 5. Desativar ou remover um módulo

- **Parar temporariamente (sem perder dados nem cadastro):** no repositório do módulo execute `docker compose down`. O Olympus marcará saúde `DOWN`, retornará `503` controlado na rota do módulo e continuará operando normalmente no restante da plataforma. Ao subir novamente (`docker compose up -d`), volta a funcionar sozinho.
- **Remover do catálogo do Olympus:** na UI em **Módulos → Excluir**. Isso remove o cadastro no `registry-service` e a rota no gateway; as permissões antigas param de ser listadas no catálogo.
- **Apagar dados do módulo:** no repositório do módulo execute `docker compose down -v` (remove o volume `<key>-db-data`).

### 6. Participar do backup da plataforma (opcional, recomendado)

A seção **Backup e restauração** de **Administração → Configurações** (`/settings`) do Olympus gera um arquivo único
com os dados da plataforma e dos módulos que implementam o **contrato de backup**. Módulo sem o contrato fica fora do
arquivo (a UI avisa, no card **Módulos**, quais estão incluídos e quais não) e precisa de `pg_dump` próprio — o que
importa em ambientes efêmeros, como um cluster recriado a cada 90 dias.

**Módulos gerados pelo template já participam:** `ExampleManifest` chama `.backup()` e o pacote `backup/`
(`TaskBackup` + `TaskBackupController` + `TaskBackupTest`) implementa o contrato para a tabela `task`. Ao criar novas
tabelas, inclua-as no `TaskBackup` (pais antes dos filhos) e estenda o teste.

1. Declare no manifest com o SDK: `ModuleManifest.builder(...)….backup()` (caminhos padrão
   `/internal/olympus/backup/export|import`) ou `.backup(exportPath, importPath)` sob `/internal/`. Em JSON puro:
   `capabilities: ["backup"]` e, opcionalmente, um objeto `backup` com `exportPath`/`importPath`.
2. Exponha `GET exportPath` (stream `application/octet-stream`) e `POST importPath?dryRun=true|false` (mesmo
   conteúdo; resposta JSON com resumo), aceitando **só** o token de serviço (`svc=olympus-backup`, `aud`
   `module:<key>`, `scope` `backup:export`/`backup:import`). Com o SDK, a primeira linha de cada endpoint é
   `BackupServiceToken.require(jwt, manifest, BackupServiceToken.SCOPE_EXPORT|SCOPE_IMPORT)` (→ `403` para qualquer
   outro token, inclusive root). Use `@PreAuthorize("isAuthenticated()")` nesses endpoints (o token não tem
   permissões; `@RequiresPermission` bloquearia a chamada). Nos testes, use
   `OlympusTestTokens.serviceToken("<key>", BackupServiceToken.SCOPE_EXPORT)`.
3. Exporte **todos os tenants**, grave a versão Flyway, recuse schema mais novo, faça o import idempotente numa
   transação (dry-run = rollback) e nunca logue conteúdo de linhas.

Contrato completo e implementação de referência reaproveitando o motor do `olympus-common`:
[backup-restore.md §9](backup-restore.md#9-contrato-de-backup-para-módulos). Exemplo de `pg_dump` para módulos sem o
contrato: [`k8s/examples/module-pgdump-cronjob.yaml`](../k8s/examples/module-pgdump-cronjob.yaml).

---

## Migração de módulos existentes (ex.: `olympus-vibemanager`, `olympus-billing`)

Se você já criou repositórios antes da adoção do GitHub Packages (`latest`) e da pasta `quality/` embarcada, migre o repositório do módulo sem recriá-lo do zero seguindo este roteiro:

1. **`pom.xml`:**
   - Adicione `<properties><olympus.sdk.version>latest</olympus.sdk.version><olympus.sdk.repo>macielbombonato/olympus</olympus.sdk.repo></properties>`.
   - Adicione o `<repository><id>github</id><url>https://maven.pkg.github.com/${olympus.sdk.repo}</url>...</repository>`.
   - Troque a versão fixa de `olympus-module-sdk` por `${olympus.sdk.version}`.
   - Alinhe o gate JaCoCo para `0.90` (linhas) e `0.80` (branches), e os perfis `security`/`quality` lendo `quality/security/config/...` (copiando o padrão de `templates/module/pom.xml`).
2. **`Dockerfile` + `docker-compose.yml` + `.env.example`:**
   - Remova `FROM scratch AS olympus-sdk` / `additional_contexts` / `OLYMPUS_SDK_DIR`.
   - Use o `Dockerfile` multi-stage de `templates/module/Dockerfile` com `--mount=type=secret,id=maven_settings` / `github_token` e a pasta `.docker/empty-secret`.
3. **Testes:**
   - Substitua qualquer classe local `TestTokens` pelos helpers oficiais `OlympusTestTokens`, `PrincipalClaims` e `TenantTestSupport` do pacote `net.bombonato.olympus.sdk.testing` (`templates/module/src/test/...`).
4. **Qualidade e CI:**
   - Copie `templates/module/quality/`, `templates/module/scripts/` e `templates/module/.github/workflows/module-ci.yml` ajustando o prefixo/porta/nome do módulo onde aplicável.

---

## Troubleshooting

| Sintoma / Erro | Causa provável | Solução |
| --- | --- | --- |
| `network olympus-net declared as external, but could not be found` | A plataforma ainda não foi iniciada com `docker compose up` | Suba a plataforma primeiro na raiz de `olympus` (`docker compose up -d --build`) |
| `Could not find artifact net.bombonato.olympus:olympus-module-sdk:pom:latest` no `docker build` | `GITHUB_TOKEN` sem escopo `read:packages`, expirado ou não configurado no `.env` / `~/.m2/settings.xml` | Gere um PAT com `read:packages`, preencha `GITHUB_TOKEN` + `GITHUB_ACTOR` no `.env` do módulo (ou `MAVEN_SETTINGS_FILE`) |
| `olympus-module-sdk:latest` continua usando código antigo | Cache local do Maven em `~/.m2` (ou layer cache do Docker) | Local: `rm -rf ~/.m2/repository/net/bombonato/olympus/olympus-module-sdk/latest && mvn -U verify`. Docker: `docker compose build --no-cache` |
| Falha no startup: `PlatformDatabaseGuard` | `DB_URL` aponta para um banco chamado `olympus_*` | Mantenha o banco exclusivo do módulo no `docker-compose.yml` (`<key>-db`, banco `<key>`) |
| Falha no startup: `TenantScopeVerifier` | Alguma `@Entity` não estende `TenantScopedEntity` | Faça todas as entidades estenderem `TenantScopedEntity` e inclua `tenant_id` na migration |
| Falha no startup: `EndpointPermissionVerifier` | Controller sem `@RequiresPermission` ou usando permissão não listada no `ModuleManifestProvider` | Anote o controller/método e declare a mesma chave `<KEY>_*` no manifest |
| Falha ao buscar manifest na UI: `Connection refused` / `UnknownHostException` | Tentou registrar `http://localhost:8091` em vez do DNS do container | Registre exatamente a URL exibida no log de startup: `http://<key>-module:<porta>` |
| Módulo cadastrado com `healthStatus = DOWN`, mas responde no container | Health check configurado errado ou aplicação demorou a subir | Confira `healthPath: /actuator/health` e clique em **Health check** na UI após o container ficar healthy |
| Menu não aparece na barra lateral após salvar o módulo | A permissão do `menu` não foi concedida ao usuário ou o JWT atual ainda não foi renovado | Conceda `<KEY>_*` a um grupo do usuário (ou faça login como `rootuser`) e refaça o login |
| Iframe em branco ou `Refused to display in a frame` | Configuração de segurança customizada bloqueando iframe | Nunca declare seu próprio `SecurityFilterChain`; use o do SDK (que envia `X-Frame-Options: SAMEORIGIN` e `frame-ancestors 'self'`) |
| `mvn verify` falha no JaCoCo (`branches covered ratio < 0.80`) | Faltam testes cobrindo desvios (`if`, ternários, toggles) | Verifique `<modulo>/target/site/jacoco/index.html` e adicione testes para ambos os ramos |
| EDR / CrowdStrike bloqueia `aquasec/trivy` em `scripts/verify.sh` | Política corporativa local no Docker | Use `IAC_SKIP_TRIVY=1 quality/security/build-time.sh` localmente; o CI no GitHub executa o scan completo |
| **Configurações → Backup e restauração** mostra o módulo como "Dados NÃO incluídos no backup" | Manifest sem `capabilities: ["backup"]`/`backup` (faltou `.backup()` no builder), caminhos fora de `/internal/` ou manifest inacessível | Declare a capability (seção 6 da manutenção), confira `GET /.well-known/module-manifest` e a linha `Platform backup:` no log de startup; o registry relê a cada consulta |
| Startup do módulo falha com `Invalid module manifest: backup path '…' must match ^/internal/…` ou `… must not be covered by publicPaths` | Caminho de backup inválido ou coberto por `publicPaths` | Use os caminhos padrão (`.backup()`) ou caminhos sob `/internal/` que não estejam em `publicPaths` |
| Backup da plataforma termina com aviso "Module … was not included" | Endpoint de export do módulo falhou, recusou o token de serviço ou excedeu 5 GB | Veja o log do módulo; aceite tokens com `svc=olympus-backup` e `aud` `module:<key>` nesses caminhos |

---

## Checklist antes de entregar um módulo

- [ ] Criado com `./scripts/new-module.sh` em repositório **fora** de `olympus/`
- [ ] `pom.xml` usa `spring-boot-starter-parent` e `olympus-module-sdk` (`latest` por padrão ou versão SemVer fixada)
- [ ] Banco PostgreSQL exclusivo no `docker-compose.yml` (`<key>-private`, sem publicar porta no host)
- [ ] Todas as entidades estendem `TenantScopedEntity` e têm migrations Flyway em `db/migration` com `tenant_id` + índices + colunas de auditoria
- [ ] Todos os endpoints protegidos com `@RequiresPermission("<KEY>_...")` declarados em um único `ModuleManifestProvider`
- [ ] Ações críticas registradas via `ModuleAuditRecorder`
- [ ] Textos e itens de menu com `i18n` em `en` e `pt-BR`
- [ ] Testes cobrindo manifest, 401/403/2xx, `X-Frame-Options: SAMEORIGIN` e **isolamento cross-tenant** (usando `sdk.testing.*`)
- [ ] `scripts/verify.sh` verde (JaCoCo ≥ 90% linhas / ≥ 80% branches + Checkstyle + segurança build-time rápida)
- [ ] `quality/security/runtime/run.sh` validado contra o módulo registrado no gateway `:8088`
- [ ] Nenhum arquivo `.env` ou segredo real commitado
- [ ] Backup: contrato de backup implementado (capability `backup`) **ou** `pg_dump` do banco do módulo documentado/agendado ([backup-restore.md](backup-restore.md#9-contrato-de-backup-para-módulos))

---

## AI prompt (paste into an agent)

```text
Você está criando um novo módulo independente para a plataforma Olympus. Trabalhe apenas dentro da pasta do novo módulo e escreva código/comentários limpos.

Leia APENAS: docs/module-authoring.md, docs/sdk.md e os arquivos gerados na pasta do módulo (pom.xml, docker-compose.yml, .env.example, application.yml, db/migration, <Key>Manifest.java, task/*.java, <Key>ModuleWebTest.java, TaskTenantIsolationTest.java, static/ui/app.js, quality/README.md). Não indexe o restante do repositório olympus; nunca edite templates/module nem crie o módulo dentro da árvore do olympus.

Início: a partir da raiz do repositório olympus, gere o repositório do módulo:
`./scripts/new-module.sh <dest-dir> <key> [port] [route-prefix]`
(<key> ^[a-z][a-z0-9-]{1,39}$, <dest-dir> fora da árvore do olympus — será um repositório Git próprio).
Em seguida substitua o domínio de exemplo "tasks" por: <DESCREVA SEU DOMÍNIO AQUI>.

Regras obrigatórias:
- Dependência única da plataforma: net.bombonato.olympus:olympus-module-sdk (versão padrão `latest` via GitHub Packages https://maven.pkg.github.com/macielbombonato/olympus; parent permanece spring-boot-starter-parent; nunca use olympus-parent nem olympus-common). Nunca escreva SecurityFilterChain próprio, decodificador JWT nem controller de manifest.
- Declare o manifest em UM único bean ModuleManifestProvider; todas as permissões começam com <KEY_UPPERCASE>_.
- Toda @Entity estende TenantScopedEntity; toda tabela tem `tenant_id uuid not null`, índice começando em `tenant_id` e colunas de auditoria (`created_at`, `created_by`, `created_by_name`, `updated_at`, `updated_by`) em migration Flyway sob `db/migration`. Nenhum SQL nativo ou JdbcTemplate sem predicado `tenant_id`.
- Todo endpoint de negócio (classe ou método) tem @RequiresPermission(<chave declarada no manifest>); somente `publicPaths` do manifest são públicos.
- Tarefas assíncronas/agendadas devem preservar o tenant via TenantTaskDecorator / TenantContext.wrap* / propagatingExecutor / runAs.
- Registre auditoria de negócio com ModuleAuditRecorder.
- Mantenha o PostgreSQL próprio do módulo (`<key>-db`, banco `<key>`, volume `<key>-db-data`) na rede privada `<key>-private`; apenas o app entra na rede externa `olympus-net`; nunca publique `ports:` no compose principal.
- Segredos apenas via `.env` (gitignored) documentado em `.env.example` (GITHUB_TOKEN read:packages / MAVEN_SETTINGS_FILE / DB_PASSWORD); Dockerfile usa apenas BuildKit secrets (nunca ARG/ENV para tokens).
- Dados da plataforma somente via PlatformClient (tenant/usuário atual). Nunca acesse bancos `olympus_*`.
- UI em `/ui/**`: envie `{type:"olympus:ready"}` para `window.parent`; aceite `{type:"olympus:context"}` apenas de `window.parent`; chame a API via `apiBase` recebido (`/api/modules/<routePrefix>`).
- i18n completo em `en` e `pt-BR` para todo `labelKey` do manifest e textos da UI.

Testes e Qualidade obrigatórios:
- Use `net.bombonato.olympus.sdk.testing.*` (`OlympusTestTokens`, `PrincipalClaims`, `TenantTestSupport`).
- Testes obrigatórios: contrato do manifest; 401/403/2xx por endpoint; `X-Frame-Options: SAMEORIGIN` em `/ui/**`; e teste de isolamento cross-tenant provando que o tenant B (inclusive root logado no tenant B) não consegue listar, ler, atualizar nem excluir registros do tenant A.
- Mantenha cobertura JaCoCo >= 90% linhas e >= 80% branches (nunca reduza os mínimos do pom.xml).
- Valide `scripts/verify.sh`, `scripts/lint-shell.sh`, `quality/security/build-time.sh --heavy` (se Docker/NVD disponíveis) e `quality/security/runtime/run.sh` após registrar no gateway.

Registro no Olympus:
`cp .env.example .env && docker compose up -d --build`
`docker compose logs <key>-module | grep "Register in Olympus"`
-> Olympus UI -> Módulos -> Registrar módulo -> URL `http://<key>-module:<port>` (nunca localhost) -> Buscar manifest -> Salvar -> conceder permissões `<KEY>_*` ao grupo/usuário.
```
