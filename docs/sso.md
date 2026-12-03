# Login único (SSO) com OpenID Connect

O Olympus aceita login por **OpenID Connect (OIDC)** em provedores configuráveis — nesta versão Google, Okta e
Salesforce (qualquer emissor OIDC padrão funciona). Microsoft Entra ID virá depois sem mudança de modelo: basta um novo
valor em `SsoProviderType` se algum provedor exigir tratamento especial. Decisão registrada em
[ADR 0014](adr/0014-sso-oidc-providers.md).

- **Só usuários existentes** entram: o SSO nunca cria contas.
- O login local (usuário/senha) e o `rootuser` continuam funcionando.
- A sessão emitida é **a mesma** do login local (JWT RS256 + refresh token rotativo + auditoria `LOGIN`).

## Visão geral do fluxo

```mermaid
sequenceDiagram
    participant B as Navegador
    participant O as Olympus (auth-service)
    participant I as Provedor (Google/Okta/Salesforce)
    B->>O: GET /api/auth/sso/{key}/start
    O-->>B: 302 para o IdP + cookie cifrado (state, nonce, PKCE)
    B->>I: login no provedor
    I-->>B: 302 /api/auth/sso/{key}/callback?code&state
    B->>O: callback (cookie + code + state)
    O->>I: troca do code (PKCE) + validação do ID token (JWKS, iss, aud, nonce)
    O-->>B: 302 /login?sso=complete + cookie de ticket (HttpOnly, 2 min)
    B->>O: POST /api/auth/sso/session (cookie)
    O-->>B: tokens (mesmo formato do login local)
```

Nenhum token aparece na URL. Os cookies são `HttpOnly`, cifrados com AES-GCM (`OLYMPUS_ENCRYPTION_KEY`) e `Secure`
quando `OLYMPUS_PUBLIC_URL` é `https`.

## Como o usuário é localizado

1. Se já existe vínculo (`sso_identity`) para o `sub` do provedor → esse usuário.
2. Senão, exige `email_verified = true` e procura o usuário pelo e-mail (sem diferenciar maiúsculas). Ao concluir o
   login, grava o vínculo `provedor + sub → usuário`; os próximos logins usam o `sub`, mesmo que o e-mail mude.
3. Nenhum usuário → recusa com a mesma mensagem genérica (`not_allowed`), sem revelar se o e-mail existe.

Depois disso valem as **mesmas regras do login local** (`AuthService` + `TenantAccessService`): usuário bloqueado,
tenant efetivamente bloqueado (inclusive pelo mestre) ou tenant não autorizado → recusa.

## Escopo: global × tenant

| Tipo | Quem vê o botão | Tenant da sessão | Quem administra |
| --- | --- | --- | --- |
| **Global** | Tela de login de qualquer tenant | O informado no login (`?tenant=` / campo *Avançado*) ou o principal do usuário | `SSO_MANAGE` **+** `SSO_GLOBAL_MANAGE` |
| **De tenant** | Só na tela de login daquele tenant (`?tenant=<chave>`) | Sempre o tenant do provedor | `SSO_MANAGE` com acesso ao tenant |

`SSO_GLOBAL_MANAGE` é de nível de plataforma (não é concedida automaticamente ao grupo Administrators). Sem ela, a
API responde `403` ao criar/alterar/excluir um provedor global ou ao ligar/desligar a opção *global*; na tela, o campo
fica desabilitado e provedores globais abrem somente leitura. A lista de tenants mostra só os tenants acessíveis ao
operador (mesma regra de `GET /me/tenants`).

## Configurar no Olympus

1. Entre com um usuário que tenha `SSO_MANAGE` (o `rootuser` tem tudo).
2. Menu **Administração → Login único (SSO)** → **Novo provedor**.
3. Preencha:
   - **Chave**: entra na URI de redirecionamento (`google`, `okta-acme`…). Letras, números e hífen.
   - **Texto do botão**: o que aparece no login (ex.: `Google`).
   - **URL do emissor (issuer)**: veja a tabela abaixo. Precisa ser `https`, exceto com
     `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=true` (só desenvolvimento, par do [mock OIDC local](#teste-local-com-o-mock-oidc)).
   - **Client ID** e **Client secret** do aplicativo criado no provedor. O segredo nunca volta na API; para manter o
     atual numa edição, deixe o campo em branco.
   - **Escopos**: padrão `openid email profile` (`openid` é sempre incluído).
   - **Domínio Google Workspace permitido** (opcional, só Google): exige que o claim `hd` seja esse domínio.
   - **Provedor global** ou **Tenant**.
4. Salve, abra o provedor de novo e **copie a URI de redirecionamento** (botão de copiar). Ela tem o formato
   `${OLYMPUS_PUBLIC_URL}/api/auth/sso/<chave>/callback`.
5. Cadastre essa URI no provedor (passos abaixo) e teste o botão na tela de login.

> `OLYMPUS_PUBLIC_URL` precisa ser **exatamente** a origem que o navegador usa (esquema + host + porta, sem barra
> final): a URI de redirecionamento e o retorno para `/login` são montados a partir dela, e os cookies do fluxo só
> voltam se o host for o mesmo. Em produção, use uma URL `https` fixa.
>
> **HTTPS só é exigido no issuer.** A URI de redirecionamento é montada a partir de `OLYMPUS_PUBLIC_URL` e é aceita
> como `http://localhost:3000/...` em desenvolvimento (o Olympus não valida o esquema dela; quem valida é o provedor —
> Google, por exemplo, aceita `http://localhost` e recusa `http://` em qualquer outro host). O **issuer** `http://` só é
> aceito com `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=true`, que deve ficar `false` em qualquer ambiente real (o
> `docker-compose.gcp.yml` o força para `false`). Os cookies do fluxo só são `Secure` quando `OLYMPUS_PUBLIC_URL` é `https`.

| Provedor | Issuer |
| --- | --- |
| Google | `https://accounts.google.com` |
| Okta | `https://<sua-org>.okta.com` (org) ou `https://<sua-org>.okta.com/oauth2/default` (authorization server) |
| Salesforce | `https://login.salesforce.com` (produção), `https://test.salesforce.com` (sandbox) ou `https://<seu-dominio>.my.salesforce.com` |

## Criar o aplicativo em cada provedor

### Google (Google Cloud Console)

1. Acesse <https://console.cloud.google.com> e selecione (ou crie) o projeto.
2. Menu ☰ → **APIs e serviços** → **Tela de permissão OAuth**: escolha *Interno* (só sua organização Workspace) ou
   *Externo*, preencha nome e e-mail de suporte e salve.
3. **APIs e serviços** → **Credenciais** → **+ Criar credenciais** → **ID do cliente OAuth**.
4. Tipo de aplicativo: **Aplicativo da Web**. Nome: `Olympus`.
5. Em **URIs de redirecionamento autorizados** → **+ Adicionar URI** → cole a URI copiada do Olympus.
6. **Criar**. Copie o **ID do cliente** e a **Chave secreta do cliente** para o Olympus.
7. Para restringir a um domínio Workspace, preencha *Domínio Google Workspace permitido* (ex.: `acme.com`).

### Okta (Admin Console)

1. Entre em `https://<sua-org>-admin.okta.com`.
2. **Applications** → **Applications** → **Create App Integration**.
3. **Sign-in method**: *OIDC - OpenID Connect*; **Application type**: *Web Application* → **Next**.
4. **Sign-in redirect URIs**: cole a URI do Olympus. **Grant type**: *Authorization Code* (padrão).
5. **Assignments**: escolha quem pode usar (grupos/pessoas) → **Save**.
6. Na aba **General**, copie **Client ID** e **Client secret**.
7. Issuer: `https://<sua-org>.okta.com` (ou o do authorization server em **Security → API**).

### Salesforce (Setup)

1. **Setup** → na busca rápida digite **External Client App Manager** (ou **App Manager** em orgs antigas) →
   **New External Client App** (ou **New Connected App**).
2. Preencha nome e e-mail de contato. Marque **Enable OAuth**.
3. **Callback URL**: cole a URI do Olympus.
4. **OAuth Scopes**: adicione `openid`, `email` e `profile` (*Access unique user identifiers / basic information*).
5. Marque **Require Proof Key for Code Exchange (PKCE)** e mantenha *Require secret for Web Server Flow* se for usar o
   segredo.
6. Salve, abra **Consumer Key and Secret** (pode exigir verificação) e copie para o Olympus.
7. Em **Policies**, defina quem pode usar o app (*Admin approved users are pre-authorized* + perfis/permission sets,
   ou *All users may self-authorize*).

## Mensagens de erro no login (`?sso_error=`)

| Código | Significado | O que verificar |
| --- | --- | --- |
| `cancelled` | Usuário cancelou no provedor | — |
| `invalid_request` | `state`/cookie ausente ou expirado (10 min), `code` inválido, nonce/assinatura inválidos | Repetir; relógio do servidor; URI de redirecionamento |
| `provider_unavailable` | Discovery/JWKS/troca de token falhou, ou segredo não decifra | Issuer, rede de saída, `OLYMPUS_ENCRYPTION_KEY` |
| `email_not_verified` | Primeiro login com e-mail não verificado no provedor | Verificar o e-mail no provedor |
| `not_allowed` | Usuário inexistente/bloqueado, tenant bloqueado ou não autorizado, domínio `hd` diferente | Cadastro do usuário, status do tenant |
| `rate_limited` | Muitas falhas para o provedor a partir do mesmo IP | Aguardar (`OLYMPUS_LOGIN_*`) |

Os detalhes ficam no log do `auth-service` (sem segredos nem tokens).

## Teste local com o mock OIDC

Para testar o login SSO sem registrar um app no Google, no Okta ou no Salesforce, o `docker-compose.yml` traz um
**mock OIDC próprio** ([`docker/mock-oidc`](../docker/mock-oidc), Node sem dependências npm, construído localmente).
Ele é um emissor OIDC completo (Authorization Code + PKCE S256, discovery, JWKS RS256, userinfo) e, no login, funciona
em um de três modos escolhidos no `.env` (`OLYMPUS_MOCK_OIDC_SESSION_PROVIDER`):

| Modo | O que acontece ao clicar no botão do SSO mock |
| --- | --- |
| `none` (padrão) | Tela local pedindo o e-mail (pré-preenchida com `OLYMPUS_MOCK_OIDC_EMAIL`, se definido) |
| `okta` | O navegador **verifica se há sessão ativa no Okta**. Com sessão: entra direto no Olympus. Sem sessão: vai para a **tela de login do Okta**; depois de entrar, na **segunda tentativa** a verificação passa |
| `google` | Igual ao `okta`, para o Google (Gmail ou Workspace) |

Nos modos `okta` e `google` você se autentica de fato no Olympus pelo fluxo SSO (o mock emite um ID token assinado, o
`auth-service` valida assinatura, issuer, audience e nonce e abre a sessão) como um usuário Olympus **já cadastrado**.
Quem pode entrar é definido no `.env` de uma de duas formas:

| Configuração | Quem entra | O que a pessoa faz na tela do mock |
| --- | --- | --- |
| `OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN=empresa.com` | **Qualquer pessoa do domínio** que esteja cadastrada no Olympus e tenha sessão ativa no Okta/Google | Digita o e-mail (ou só a parte antes do `@`); só `@empresa.com` é aceito |
| `OLYMPUS_MOCK_OIDC_EMAIL=voce@empresa.com` (sem domínio) | Sempre esse usuário | Nada (entra direto) |

Com os dois definidos, o domínio manda e o e-mail serve só de valor sugerido. O mock **filtra pelo domínio**; a
exigência de **cadastro prévio** é do Olympus (o SSO nunca cria contas): e-mail de alguém não cadastrado volta
`not_allowed`.

> ⚠️ **Nunca em produção.** O mock emite token para o e-mail configurado sem provar quem você é. Ele só inicia com
> `OLYMPUS_ENV=local` (ver [Travas](#travas-contra-uso-em-produção)).

### O que a verificação de sessão faz (e o que não faz)

O navegador **não consegue ler a sessão de outro site** (same-origin policy). Por isso a verificação é uma heurística
de melhor esforço, feita só pelo seu navegador: a página do mock tenta carregar uma **imagem** do Okta/Google que só
existe quando há sessão ativa (no Okta, a página de login redireciona direto para um favicon se você já está logado; sem
sessão ela devolve HTML e a imagem falha). Consequências, ditas com franqueza:

- **Não identifica quem está logado.** O e-mail do token é o que a pessoa digitou (ou o fixo do `.env`), não o do
  Okta/Google: quem tem sessão ativa poderia digitar o e-mail de outro colega do domínio. É aceitável só porque o mock
  roda na sua máquina e nunca em produção. Para identidade real é
  preciso um app registrado no provedor (conta de desenvolvedor própria no Okta/Google/Salesforce ou pedido ao time de
  identidade da empresa).
- **Pode falhar por bloqueio do navegador** (cookies de terceiros bloqueados, Safari/Firefox, política corporativa) ou
  porque o provedor mudou a página. Por isso, na segunda tentativa sem detecção, o mock mostra **"Verificar de novo"**,
  **"Abrir login"** e, com `OLYMPUS_MOCK_OIDC_SESSION_FALLBACK=confirm` (padrão), **"Já estou logado (confirmar
  manualmente)"**. Com `deny` essa confirmação não existe e só a detecção automática libera o acesso.
- As URLs usadas para detectar a sessão e para o login são configuráveis (`OLYMPUS_MOCK_OIDC_OKTA_PROBE_URL`,
  `OLYMPUS_MOCK_OIDC_OKTA_LOGIN_URL`, `OLYMPUS_MOCK_OIDC_GOOGLE_PROBE_URL`, `OLYMPUS_MOCK_OIDC_GOOGLE_LOGIN_URL`). Os
  padrões **não foram validados contra um Okta/Google reais** (sem acesso neste ambiente): o do Okta usa
  `<org>/login/login.htm?fromURI=/favicon.ico` e o do Google usa o `CheckCookie` histórico para uma imagem do Google.
  Se a detecção nunca acontecer no seu navegador, ajuste a URL ou use a confirmação manual.

```mermaid
flowchart TD
    A["Olympus: clicar em 'Mock SSO'"] --> B["Mock /authorize → página de verificação"]
    B --> C{"Navegador detecta sessão<br/>no Okta/Google?"}
    C -- sim --> H["Mock emite o code → Olympus (callback) → tela inicial"]
    C -- não, 1ª tentativa --> D["Vai para o login real do Okta/Google<br/>(cookie marca a 1ª tentativa)"]
    D --> E["Você entra no provedor e volta ao Olympus"]
    E --> A
    C -- não, 2ª tentativa --> F{"FALLBACK"}
    F -- confirm --> G["Botão 'Já estou logado' (manual)"] --> H
    F -- deny --> I["Verificar de novo / abrir login"]
```

### Passo a passo

1. **Variáveis no `.env`** (`cp .env.example .env`, se ainda não existir):

   ```dotenv
   OLYMPUS_ENV=local
   OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=true     # o auth-service aceita o issuer http:// do mock (e tokens do mock)
   OLYMPUS_MOCK_OIDC_ENABLED=true             # liga o mock (padrão false)
   OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN=empresa.com # quem do domínio, já cadastrado no Olympus, pode entrar
   # OLYMPUS_MOCK_OIDC_EMAIL=voce@empresa.com # alternativa: e-mail fixo (entra sem digitar)
   # --- escolha UM modo ---
   OLYMPUS_MOCK_OIDC_SESSION_PROVIDER=okta    # none | okta | google
   OLYMPUS_MOCK_OIDC_OKTA_URL=https://sua-org.okta.com   # só no modo okta
   # OLYMPUS_MOCK_OIDC_GOOGLE_HD=empresa.com  # só google: claim hd; vazio = deriva do domínio (nenhum para gmail.com)
   # COMPOSE_PROFILES=mock-oidc               # opcional: evita repetir --profile a cada comando
   ```

   `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=true` e o mock são um **par**: sem o primeiro, o cadastro do provedor recusa o
   issuer `http://` e o `auth-service` recusa tokens do mock (`not_allowed`). Ao terminar, volte para `false`.
   O servidor do mock não inicia se faltar algo (`mock-oidc RECUSADO: …` em `docker compose logs mock-oidc`): por
   exemplo `okta` sem `OLYMPUS_MOCK_OIDC_OKTA_URL` https, ou `okta`/`google` sem `OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN` nem
   `OLYMPUS_MOCK_OIDC_EMAIL`.
2. **Nome `mock-oidc` no navegador** (uma vez, precisa de administrador). O issuer é `http://mock-oidc:9099/default` e
   precisa ser **idêntico** para o navegador e para o `auth-service`:

   ```bash
   echo "127.0.0.1 mock-oidc" | sudo tee -a /etc/hosts
   ```

   (Windows: `C:\Windows\System32\drivers\etc\hosts`, linha `127.0.0.1 mock-oidc`.)
3. **Subir a stack com o mock** (o `auth-service` precisa reiniciar para ler `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER`):

   ```bash
   docker compose --profile mock-oidc up -d --build
   docker compose ps mock-oidc                 # deve ficar "healthy"
   curl -s http://mock-oidc:9099/default/.well-known/openid-configuration | head -c 300
   ```

   Se o `mock-oidc-guard` recusar, `docker compose logs mock-oidc-guard` mostra o motivo.
4. **Cadastrar o provedor** — menu **Administração → Login único (SSO)** → **Novo provedor**:

   | Campo | Valor |
   | --- | --- |
   | Chave | `mock` |
   | Texto do botão | `Mock SSO` |
   | URL do emissor (issuer) | `http://mock-oidc:9099/default` |
   | Client ID | qualquer valor, ex.: `olympus` (o mock aceita qualquer um) |
   | Client secret | em branco (cliente público: o Olympus usa só PKCE) — ou qualquer valor, o mock não valida |
   | Escopos | `openid email profile` |
   | Domínio Google Workspace permitido | vazio (ou o domínio, se `OLYMPUS_MOCK_OIDC_GOOGLE_HD` estiver definido) |
   | Provedor global | marcado (ou escolha um tenant) |

   A URI de redirecionamento (`http://localhost:3000/api/auth/sso/mock/callback`) não precisa ser cadastrada no mock: ele
   aceita qualquer `redirect_uri` cujo host seja `localhost` ou `127.0.0.1` (`OLYMPUS_MOCK_OIDC_REDIRECT_HOSTS`).
5. **Cadastrar no Olympus cada pessoa que vai entrar**, com o e-mail do domínio (**Administração → Usuários**). O SSO
   nunca cria contas; quem não estiver cadastrado recebe `not_allowed`.
6. **Testar** (modo `okta` ou `google`):
   1. Abra `http://localhost:3000` e clique em **Mock SSO**.
   2. Com `OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN`, digite seu e-mail do domínio e clique em **Entrar** (o e-mail fica salvo no
      navegador para a próxima vez). Com sessão ativa detectada, você cai na tela inicial do Olympus.
   3. Sem sessão, o mock mostra "Sessão do Okta não detectada" e leva você ao login real. Entre no Okta (ou Google),
      **volte para `http://localhost:3000` e clique em Mock SSO de novo**: a verificação passa. Se o navegador bloquear a
      detecção, use o botão **"Já estou logado (confirmar manualmente)"**.
   4. Confira o `LOGIN` com `sso=mock` em **Auditoria**.
7. Cenários negativos: e-mail sem usuário Olympus (`not_allowed`), usuário ou tenant bloqueado,
   `OLYMPUS_MOCK_OIDC_EMAIL_VERIFIED=false` (`email_not_verified` no primeiro login).

### Como ver no log que o login foi via SSO Mock

O mock envia no ID token o claim `olympus_sso_mock` (`okta`, `google` ou `local`). Quando o `auth-service` concede a
sessão a um token assim, ele escreve um bloco **WARN** impossível de confundir com um login real:

```text
##############################################################################
#  SSO MOCK  >>>  USUARIO AUTENTICADO VIA SSO MOCK (DESENVOLVIMENTO LOCAL)
#  Usuario: voce@empresa.com
#  Provedor Olympus: mock   |   IdP simulado: okta
#  Isto NAO e uma autenticacao real.
##############################################################################
```

```bash
docker compose logs auth-service | grep -A5 "SSO MOCK"
```

O próprio mock também registra cada emissão (`docker compose logs mock-oidc`), indicando se a sessão foi **detectada
pelo navegador** ou **confirmada manualmente**. Além disso, o `auth-service` **recusa** (`not_allowed`, log `ERROR`
"SSO MOCK token REFUSED") qualquer token com esse claim quando `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=false`, o padrão e o
valor forçado em produção.

### Por que `http://mock-oidc:9099/default` (e não `localhost`)

O `auth-service` (container) lê o discovery do issuer; o navegador (host) abre a URL de autorização que o discovery
publica. O Spring exige que o `issuer` do discovery seja **igual** ao cadastrado. Com `localhost` o container chamaria
ele mesmo. Por isso:

```mermaid
flowchart LR
    B["Navegador (host)"] -- "mock-oidc → 127.0.0.1 (/etc/hosts)<br/>porta 9099 publicada em 127.0.0.1" --> M
    A["auth-service (container)"] -- "alias de rede mock-oidc<br/>olympus-net, porta 9099" --> M["mock-oidc<br/>porta 9099"]
```

| Abordagem | Navegador | auth-service | Observação |
| --- | --- | --- | --- |
| **`http://mock-oidc:9099/default`** (adotada) | `/etc/hosts` → `127.0.0.1 mock-oidc` | alias da rede Docker | Funciona igual em macOS/Linux/Windows; precisa de 1 linha no hosts |
| `http://host.docker.internal:9099/default` | resolve sozinho no Docker Desktop (macOS/Windows); no Linux exige `127.0.0.1 host.docker.internal` no hosts | exige `extra_hosts: ["host.docker.internal:host-gateway"]` no `auth-service` (Linux) | Alternativa; não foi adotada para não alterar o `auth-service` |
| `http://localhost:9099/default` | funciona | **não funciona** (o container não alcança o host por `localhost`) | Não usar |

A porta de escuta dentro do container é a mesma do host (`OLYMPUS_MOCK_OIDC_PORT`), em vez de `9099:8080`: a porta
`8080` é reservada no host e o issuer precisa ser o mesmo nos dois lados. Se mudar a porta, cadastre o issuer novamente.

### Travas contra uso em produção

| Camada | O que faz |
| --- | --- |
| Compose `profiles: ["mock-oidc"]` | `docker compose up` comum não inicia o mock |
| `mock-oidc-guard` (job que termina) | O `mock-oidc` só inicia depois dele. Recusa (`exit 1`, mensagem clara) se `OLYMPUS_ENV` não for **exatamente** `local` (vazio também recusa), se `OLYMPUS_MOCK_OIDC_ENABLED` não for `true`, se `SPRING_PROFILES_ACTIVE` contiver `prod` ou se `COMPOSE_FILE` incluir o `docker-compose.gcp.yml` |
| Próprio servidor do mock | Repete as mesmas checagens ao iniciar (`mock-oidc RECUSADO: …`); só aceita `redirect_uri` em `localhost`/`127.0.0.1` |
| Rede | Porta publicada só em `127.0.0.1`; sem acesso pela LAN |
| `auth-service` | Recusa tokens do mock (claim `olympus_sso_mock`) se `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER` não for `true` |
| `docker-compose.gcp.yml` | Não menciona o mock e **força** `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER: "false"` no `auth-service`; `.env.gcp.example` traz `OLYMPUS_ENV=production` |
| CI (`scripts/check-prod-guards.sh`, chamado por `quality/security/scan-iac.sh`) | Falha se `mock-oidc` aparecer em `docker-compose.gcp.yml`, `k8s/`, `deploy/`, `scripts/gcp`, `scripts/heroku`; se um arquivo de produção ligar o issuer http:// ou `OLYMPUS_ENV=local`; ou se os padrões seguros do `docker-compose.yml`/`.env.example`/mock forem alterados |

Observação: o `docker-compose.gcp.yml` é um **override** mesclado ao `docker-compose.yml`, então a definição do mock
existe no arquivo-base; ela é inerte sem o profile e sem as condições acima. Kubernetes (`k8s/`) e Heroku não usam o
`docker-compose.yml` e não contêm o mock.

### Detalhes do servidor do mock

- Endpoints sob `/default`: `/.well-known/openid-configuration`, `/authorize`, `/token`, `/userinfo`, `/jwks`; saúde em
  `GET /isalive`. PKCE S256 obrigatório, `code` de uso único (60 s), chave RSA gerada a cada início (reiniciar o mock
  invalida tokens e sessões pendentes).
- Claims emitidos: `sub` (`mock:<idp>:<e-mail>`), `email`, `email_verified`, `name`, `preferred_username`, `hd` (só
  modo `google`: `OLYMPUS_MOCK_OIDC_GOOGLE_HD` ou o domínio, exceto `gmail.com`) e `olympus_sso_mock`. Com
  `OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN`, o servidor recusa (400) qualquer e-mail fora do domínio, também na confirmação manual.
- Container endurecido: usuário não root (`node`), `read_only`, `cap_drop: ALL`, `no-new-privileges`, `/tmp` em tmpfs,
  healthcheck em `GET /isalive`.
- Testes do mock (sem Docker): `cd docker/mock-oidc && node --test`.

## Backup e restore

As tabelas `sso_provider` e `sso_identity` entram no backup do banco `olympus_auth`. Backups antigos (sem essas tabelas)
continuam restauráveis: as tabelas ficam vazias. Os **client secrets são cifrados com `OLYMPUS_ENCRYPTION_KEY`** — ao
restaurar em outra instância, use a mesma chave; caso contrário, regrave os segredos na tela (o login SSO responde
`provider_unavailable` até lá). Ver [backup-restore.md](backup-restore.md).

## Pendências conhecidas

- **X-Forwarded-For / limitador de login**: corrigido. O auth usa `server.forward-headers-strategy: native`, então o
  IP da chave do limitador (login local e callback SSO) vem do Tomcat, que só aceita `X-Forwarded-For` de proxies
  internos. Um cabeçalho forjado pelo cliente não altera a chave. No Heroku, a chave pode ser o IP de saída do gateway
  (ver [deploy-heroku.md](deploy-heroku.md)).
- **Entra ID**: planejado; o modelo (`type`, `issuer_uri`, `allowed_hosted_domain`) já comporta.
- O SSO não faz logout no provedor (single logout): sair do Olympus encerra só a sessão do Olympus.
