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
   - **URL do emissor (issuer)**: veja a tabela abaixo. Precisa ser `https` (exceto com
     `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=true`, só para desenvolvimento).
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

## Teste manual sem um provedor real

1. Suba um emissor OIDC de teste local, por exemplo o [mock-oauth2-server](https://github.com/navikt/mock-oauth2-server)
   (`docker run -p 9099:8080 ghcr.io/navikt/mock-oauth2-server`) — issuer `http://localhost:9099/default`.
2. No `.env` do Olympus: `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=true` (**apenas** em desenvolvimento) e
   `docker compose up -d --build`.
3. Cadastre um provedor com esse issuer, client id qualquer e sem segredo; marque *global*.
4. Crie um usuário com o mesmo e-mail que você informará no formulário do mock (claims `email` e
   `email_verified: true`).
5. Faça login pelo botão; confira em **Auditoria** o `LOGIN` com `sso=<chave>`.
6. Teste também: usuário inexistente (`not_allowed`), usuário bloqueado, tenant bloqueado e cancelar (`cancelled`).

> O issuer precisa ser alcançável **a partir do container** `auth-service` (use o nome do serviço na rede Docker ou
> `host.docker.internal`) e o navegador precisa alcançar a URL de autorização que o discovery publica.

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
