# Instalador de módulos hospedados pela interface (`module-deployer`)

Este guia descreve como habilitar e operar a instalação, atualização, controle e desinstalação de módulos **diretamente pela interface do Olympus** (a partir de um repositório **Git HTTPS** ou de um arquivo **`.zip`**), sem precisar acessar o console do servidor.

> **Importante:** hospedar e compilar módulos a partir de código-fonte exige acesso ao Docker Engine do servidor. Por isso, este recurso é **opt-in** (desabilitado no `docker-compose.yml` principal), protegido por **chaves próprias** e restrito à permissão de plataforma **`MODULE_DEPLOY`** (apenas `rootuser` / `Root Group` por padrão).

## Arquitetura

```mermaid
flowchart LR
  UI["UI Olympus<br/>(Administração → Módulos)"]
  GW["Spring Cloud Gateway<br/>JWT RS256"]
  REG["registry-service<br/>@PreAuthorize(MODULE_DEPLOY)<br/>tabela module_deployment"]
  DEP["module-deployer (opt-in)<br/>rede isolada olympus-deployer-net<br/>sem porta no host"]
  SOCK["/var/run/docker.sock"]
  MOD["Containers do módulo<br/>+ Postgres próprio<br/>na rede olympus-net"]

  UI -->|"Bearer JWT"| GW -->|"Bearer JWT"| REG
  REG -->|"X-Olympus-Deployer-Key<br/>(timing-safe SHA-256)"| DEP
  DEP --> SOCK --> MOD
  GW -.->|"rotas dinâmicas após registro"| MOD
```

## Modelo de segurança em camadas

| Camada | Controle aplicado |
|---|---|
| **1. Opt-in por Compose** | O `docker-compose.yml` principal **não** monta `/var/run/docker.sock`. O `module-deployer` só sobe quando você inclui `-f docker-compose.deployer.yml`. |
| **2. Permissão dedicada (`MODULE_DEPLOY`)** | Permissão de plataforma (`platformLevel = true`): **não** é concedida aos grupos `Administrators` nem `Users`. Apenas `rootuser` / `Root Group` tem acesso inicial; outros usuários só recebem por concessão explícita (grupo ou direto no usuário). |
| **3. Chave dedicada (`OLYMPUS_DEPLOYER_KEY`)** | Cabeçalho `X-Olympus-Deployer-Key` validado com `crypto.timingSafeEqual(sha256(...))`. Exige mínimo de 24 caracteres, recusa valores `change-me` e **recusa reutilizar `OLYMPUS_INTERNAL_KEY`** (validado também pelo `ProdSecretsCheck` em `prod`). |
| **4. Isolamento de rede** | `module-deployer` **não publica nenhuma porta no host** e só conversa com `registry-service` na rede interna `olympus-deployer-net`. |
| **5. Origens e anti-SSRF** | Git aceita apenas `https://` sem credenciais na URL, bloqueia `localhost`, IPs privados (RFC 1918), link-local (`169.254.*`), `.local` e `.internal`, e aceita lista branca opcional via `OLYMPUS_DEPLOYER_ALLOWED_GIT_HOSTS`. |
| **6. Validação de `.zip` e `docker-compose.yml`** | `.zip` validado por magic bytes (`PK\x03\x04`), sem `..`, sem caminhos absolutos, sem symlinks e até 128 MB. O `docker-compose.yml` do módulo é rejeitado se contiver `privileged: true`, `docker.sock`, `network_mode: host`, `pid/ipc: host` ou `ports:` publicados no host. |
| **7. Credenciais transitórias** | Tokens Git e GitHub Packages nunca são gravados em banco, `.env` ou logs de auditoria; o clone usa `GIT_ASKPASS` temporário (`0700`) apagado em `finally` e os logs passam por redação de segredos. |
| **8. Proteção contra perda de dados** | Desinstalar com remoção de volumes Docker (`purgeData=true`) exige digitar exatamente o `slug` do módulo (validado no frontend e no backend). |
| **9. Backup/Restauração** | A tabela `module_deployment` faz parte do backup lógico do `registry-service` (`RegistryBackupConfig`). |

## Como habilitar

### Ambiente local (Docker Compose)

1. Gere uma chave dedicada (diferente de `OLYMPUS_INTERNAL_KEY`):

```bash
openssl rand -hex 32
```

2. Adicione ao `.env` da raiz:

```env
OLYMPUS_DEPLOYER_KEY=<cole-a-chave-gerada>
# Opcional: restringir quais hosts Git HTTPS são aceitos
OLYMPUS_DEPLOYER_ALLOWED_GIT_HOSTS=github.com
```

3. Suba o Olympus com o override `docker-compose.deployer.yml`:

```bash
docker compose -f docker-compose.yml -f docker-compose.deployer.yml up -d --build
```

### Produção em VM (GCP Compute Engine)

Adicione `OLYMPUS_DEPLOYER_KEY` ao `.env` da VM (mantido no Secret Manager) e suba com os dois overrides:

```bash
docker compose -f docker-compose.yml -f docker-compose.gcp.yml -f docker-compose.deployer.yml up -d --build
```

> **GKE e Heroku:** nesses ambientes não há Docker daemon local no servidor da aplicação. A tela continua exibindo o aviso de que o instalador está desabilitado, e os módulos seguem sendo implantados via manifests Kubernetes ([`docs/deploy-modules-k8s.md`](deploy-modules-k8s.md)) ou apps Heroku ([`docs/deploy-heroku-modules.md`](deploy-heroku-modules.md)).

## Como usar pela interface gráfica

1. Entre como **`rootuser`** (ou um usuário que recebeu explicitamente a permissão **`MODULE_DEPLOY`**).
2. Abra **Administração → Módulos**.
3. Clique em **Instalar do código-fonte** (ou role até a seção **Módulos hospedados**).
4. Informe um **slug** (ex.: `kso-fy27`, usado como nome do projeto Docker Compose) e escolha:
   - **Repositório Git (HTTPS):** informe a URL `https://...`, opcionalmente branch/tag e token PAT (para repositórios privados); ou
   - **Arquivo `.zip`:** envie o pacote do código-fonte do módulo (até 128 MB) contendo `docker-compose.yml`.
5. Acompanhe o progresso na janela **Logs** (abas **Build e deploy** e **Containers**).
6. Quando o status passar para **Em execução**, clique em **Registrar no Olympus** para importar o manifesto (rotas, menu lateral e permissões) automaticamente.

## Concedendo acesso a outros usuários

Por padrão, somente `rootuser` / `Root Group` possui `MODULE_DEPLOY`. Para delegar a outra pessoa:

- **Via grupo:** **Administração → Grupos** → crie/edite um grupo dedicado (ex.: *Module Operators*) → adicione a permissão **`MODULE_DEPLOY`** → inclua o usuário no grupo.
- **Diretamente no usuário:** **Administração → Usuários** → edite o usuário → aba de permissões diretas → adicione **`MODULE_DEPLOY`**.

## Variáveis de ambiente do `module-deployer`

| Variável | Obrigatória | Padrão | Descrição |
|---|---|---|---|
| `OLYMPUS_DEPLOYER_KEY` | Sim (quando habilitado) | — | Chave compartilhada entre `registry-service` e `module-deployer` (≥ 24 chars, distinta de `OLYMPUS_INTERNAL_KEY`). |
| `OLYMPUS_DEPLOYER_ALLOWED_GIT_HOSTS` | Não | *(vazio — qualquer HTTPS público)* | Lista separada por vírgulas de domínios Git permitidos (ex.: `github.com,gitlab.com`). |
| `OLYMPUS_DEPLOYER_MAX_ZIP_MB` | Não | `128` | Limite de tamanho do upload `.zip` em MB. |
| `OLYMPUS_DEPLOYER_BUILD_TIMEOUT_MS` | Não | `900000` (15 min) | Tempo máximo por execução de build/deploy. |
