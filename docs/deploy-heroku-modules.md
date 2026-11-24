# Módulos do Olympus no Heroku

Complemento de [`deploy-heroku.md`](deploy-heroku.md): como publicar um **módulo externo** (repositório próprio, com
banco próprio — ADRs [0008](adr/0008-independent-module-repos-and-startup.md) e
[0009](adr/0009-module-sdk-db-per-module-tenant-isolation.md)) quando a plataforma roda no Heroku. Exemplo: o módulo
**Vibe Manager** (`olympus-vibemanager`, chave `vm`).

## 1. Desenho

Cada módulo vira **um app Heroku** com **um Heroku Postgres só dele**. Como não há rede privada (fora de Private
Spaces), o registry e o gateway falam com o módulo pela URL HTTPS pública dele.

```mermaid
flowchart LR
  W[app web<br/>nginx] --> G[app gateway]
  G -->|"/api/modules/&lt;prefixo&gt;/** → HTTPS"| M["app &lt;prefixo&gt;-mod-vm"]
  RG[app registry] -->|"manifest + health (HTTPS)"| M
  C[app core] -->|"backup com token de serviço"| M
  M -->|"JWKS + perfil/tenant (HTTPS)"| A[app auth]
  M --- DB[(Heroku Postgres<br/>do módulo)]
```

| Item | Docker Compose (hoje) | Heroku |
| --- | --- | --- |
| Rede | `olympus-net` + rede privada do banco | Nenhuma: URLs públicas HTTPS |
| Banco | `vm-db` no compose do módulo | Add-on Heroku Postgres no app do módulo |
| URL registrada no admin | `http://vm-module:8090` | `https://<prefixo>-mod-vm-xxxxxxxxxxxx.herokuapp.com` |
| Porta | Fixa (`8090`) | `$PORT` |

## 2. Ajustes no repositório do módulo (uma vez)

| Ajuste | Por quê | Situação |
| --- | --- | --- |
| `server.port: ${PORT:8090}` no `application.yml` | O Heroku exige escutar em `$PORT` (erro R10) | O template (`templates/module`) **já vem assim**. Módulos antigos como o Vibe Manager (`server.port: 8090`) precisam dessa troca de uma linha — não foi feita neste repositório |
| Banco a partir de `DATABASE_URL` | O add-on entrega `postgres://…`; o módulo lê `DB_URL`/`DB_USERNAME`/`DB_PASSWORD` | O `olympus-module-sdk` **não** converte `DATABASE_URL` (a conversão automática existe só em `olympus-common`, usado pelos serviços da plataforma). Veja as opções abaixo |
| Imagem sem root | O Heroku roda containers sem root | O template e o Vibe Manager já usam `USER` não-root |

Opções para o banco do módulo:

| Opção | Como | Prós / contras |
| --- | --- | --- |
| **A. Copiar as credenciais** (simples) | `heroku pg:credentials:url -a APP` e preencher `DB_URL=jdbc:postgresql://HOST:5432/BANCO?sslmode=require`, `DB_USERNAME`, `DB_PASSWORD` como Config Vars | Sem código. **Quebra quando o Heroku rotacionar a senha**: repita o comando e atualize as 3 variáveis |
| **B. Conversão no boot** (robusta) | Copiar para o módulo a classe `DatabaseUrlEnvironmentPostProcessor` de `platform/olympus-common` (+ a linha em `META-INF/spring.factories`) | Acompanha a rotação automaticamente. Recomendação futura: oferecer isso no próprio SDK |

## 3. Passo a passo

Troque `troque-olympus` pelo prefixo da plataforma e `vm` pela chave do módulo.

### 3.1 Criar o app e o banco

**Dashboard:** **New → Create new app** → nome `troque-olympus-mod-vm`, **mesma região** da plataforma → **Create
app**. Aba **Resources** → **Add-ons** → `Heroku Postgres` → **Essential 0** → **Submit Order Form**.

**CLI:**

```bash
heroku apps:create troque-olympus-mod-vm --stack container --region us
heroku addons:create heroku-postgresql:essential-0 -a troque-olympus-mod-vm --wait
heroku apps:info -a troque-olympus-mod-vm      # anote a Web URL real
```

### 3.2 Config Vars do módulo

| Variável | Obr. | Segredo? | Valor sugerido |
| --- | --- | --- | --- |
| `OLYMPUS_JWKS_URI` | Sim | Não | `https://troque-olympus-auth-xxxxxxxxxxxx.herokuapp.com/.well-known/jwks.json` |
| `OLYMPUS_PLATFORM_URL` | Sim | Não | `https://troque-olympus-auth-xxxxxxxxxxxx.herokuapp.com` (perfil/tenant via SDK) |
| `OLYMPUS_ISSUER` | Sim | Não | `olympus` |
| `OLYMPUS_MODULE_BASE_URL` | Sim | Não | a URL HTTPS **do próprio módulo** (aparece no log "Register in Olympus with base URL") |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | Sim (opção A) | `DB_PASSWORD` sim | de `heroku pg:credentials:url` (com `?sslmode=require`) |
| `SPRING_PROFILES_ACTIVE` | Se o módulo tiver perfil `prod` | Não | `prod` |
| `JAVA_TOOL_OPTIONS` | Recomendada | Não | as flags de 512 MB/1 GB de [`deploy-heroku.md` §6.1](deploy-heroku.md#61-tamanho-dos-dynos-e-flags-da-jvm) |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | Recomendada | Não | `5` |

Dashboard: app → **Settings** → **Reveal Config Vars** → **Add**. CLI:

```bash
heroku config:set -a troque-olympus-mod-vm OLYMPUS_ISSUER=olympus \
  OLYMPUS_JWKS_URI="https://troque-olympus-auth-xxxxxxxxxxxx.herokuapp.com/.well-known/jwks.json" \
  OLYMPUS_PLATFORM_URL="https://troque-olympus-auth-xxxxxxxxxxxx.herokuapp.com" \
  OLYMPUS_MODULE_BASE_URL="https://troque-olympus-mod-vm-xxxxxxxxxxxx.herokuapp.com" \
  SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5 >/dev/null
```

### 3.3 Build, push e release

No repositório do módulo (o Vibe Manager compila o SDK a partir do código-fonte do Olympus pelo contexto nomeado
`olympus-sdk`; veja o cabeçalho do `Dockerfile` dele):

```bash
heroku container:login
docker build --platform linux/amd64 --provenance=false \
  --build-context olympus-sdk=/caminho/para/olympus/platform/olympus-module-sdk \
  -t registry.heroku.com/troque-olympus-mod-vm/web .
docker push registry.heroku.com/troque-olympus-mod-vm/web
heroku container:release web -a troque-olympus-mod-vm
heroku logs --tail -a troque-olympus-mod-vm     # "Started ..." e "Register in Olympus with base URL: https://..."
```

Módulos gerados pelo template baixam o SDK do GitHub Packages: passe o `settings.xml` como segredo do BuildKit
(`--secret id=maven_settings,src=$HOME/.m2/settings.xml`), nunca como `ARG`/`ENV`.

### 3.4 Validar o manifest e registrar

```bash
curl -fsS https://troque-olympus-mod-vm-xxxxxxxxxxxx.herokuapp.com/.well-known/module-manifest | head -c 300
curl -fsS https://troque-olympus-mod-vm-xxxxxxxxxxxx.herokuapp.com/actuator/health
```

Na UI do Olympus: **Módulos → Registrar módulo** → URL base = a URL HTTPS do módulo (sem barra final) → **Buscar
manifest** → **Salvar** → conceda as permissões `VM_*` a um grupo ou usuário
([`module-authoring.md`](module-authoring.md), passo 5). Em até ~10 s o gateway carrega a rota
(`OLYMPUS_ROUTES_REFRESH`) e o módulo aparece no menu, renderizado em iframe pela própria origem da UI.

## 4. Segurança do módulo público

O app do módulo é alcançável diretamente pela internet. O que o protege (verificado no SDK):

| Camada | Comportamento | Onde |
| --- | --- | --- |
| Autenticação | Todo caminho fora do manifest público exige JWT RS256 válido do auth: assinatura (JWKS), emissor e audiência `olympus` | `OlympusModuleSecurityAutoConfiguration` (`olympus-module-sdk`) |
| Autorização | `@RequiresPermission` verificado no próprio módulo (o JWT carrega as permissões) | `RequiresPermissionInterceptor`, `EndpointPermissionVerifier` |
| Isolamento de tenant | `TenantContextFilter` abre o tenant do token; `TenantScopedEntity` filtra/valida cada linha | `sdk/tenant`, `sdk/persistence` |
| Backup (`/internal/olympus/backup/**`) | Só aceita o token de serviço emitido pelo auth para aquele módulo (`svc=olympus-backup`, `aud module:<chave>`, escopo) | `BackupServiceToken` |
| Banco | Add-on exclusivo do módulo; `PlatformDatabaseGuard` recusa bancos `olympus_*` | `sdk/persistence` |

Risco residual: os caminhos que o manifest declara públicos e o health ficam abertos (por desenho); chamadas diretas
não passam pelo gateway (cabeçalhos de segurança, bloqueio de `/actuator` além do health). Não divulgue a URL do
módulo e não cadastre domínio próprio para ele. Isolamento de rede real exige Private Spaces
([`deploy-heroku.md` §3.3](deploy-heroku.md#33-opções-para-reduzir-a-superfície)).

## 5. Custo, atualização e remoção

| Item | Aproximado/mês (confira os preços) |
| --- | --- |
| Dyno Basic / Standard-1X | US$ 7 / 25 |
| Heroku Postgres Essential-0 / 1 | US$ 5 / 9 |

- **Atualizar:** repita o build/push/release (3.3); se o manifest mudou (permissões, menus, i18n), clique em
  **Atualizar manifest** em **Módulos** na UI.
- **Rollback:** `heroku releases:rollback -a troque-olympus-mod-vm` (não desfaz migrations).
- **Backup:** módulos com o contrato de backup entram no backup da UI; os sem contrato precisam de
  `heroku pg:backups:capture -a troque-olympus-mod-vm` + `heroku pg:backups:download`.
- **Remover:** desative/remova o módulo na UI primeiro, depois `heroku apps:destroy -a troque-olympus-mod-vm --confirm troque-olympus-mod-vm`
  (apaga também o banco do módulo).

## 6. Troubleshooting

| Sintoma | Causa | Solução |
| --- | --- | --- |
| R10 no módulo | Porta fixa `8090` | `server.port: ${PORT:8090}` (seção 2) |
| `Connection refused`/erro de SSL no boot | `DB_URL` sem `sslmode=require` ou credenciais rotacionadas | Refaça a opção A ou adote a B |
| Registro falha "manifest" 502 | URL errada, módulo dormindo/caído, ou `http://` em vez de `https://` | Teste o `curl` do manifest (3.4) |
| 401 no módulo depois do login | `OLYMPUS_JWKS_URI`/`OLYMPUS_ISSUER` errados | Use a URL real do auth e `olympus` |
| Módulo não aparece no menu | Permissões `<CHAVE>_*` não concedidas, ou gateway sem a rota | Conceda as permissões; veja `heroku logs -a ...-gateway` |
