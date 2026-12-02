# ADR 0014 — Login único (SSO) com provedores OpenID Connect configuráveis

- Status: aceito
- Relacionadas: [ADR 0005](0005-tokens-and-key-management.md) (tokens), [ADR 0012](0012-platform-backup-restore.md)
  (backup), [ADR 0013](0013-tenant-hierarchy-and-multi-tenant-users.md) (acesso a tenants)
- Guia: [`docs/sso.md`](../sso.md)

## Contexto

Clientes querem entrar com a conta corporativa (Google Workspace, Okta, Salesforce; Entra ID em seguida) sem abrir mão
do modelo atual: usuários cadastrados pelo administrador, sessão JWT RS256 + refresh rotativo, isolamento por tenant
e auditoria. Provedores precisam ser cadastrados em tempo de execução (sem redeploy), alguns valendo para toda a
plataforma e outros só para um tenant.

## Decisão

- **OIDC Authorization Code + PKCE (S256) + nonce**, implementado no `auth-service` usando o Spring Security OAuth2
  Client **como biblioteca** (discovery, resolução do pedido, troca do code e validação do ID token por JWKS/iss/aud/
  nonce) — sem `oauth2Login()` nem sessão HTTP: o serviço continua stateless.
- O estado pendente (state, nonce, code verifier, tenant) vai num **cookie cifrado** (AES-GCM com
  `OLYMPUS_ENCRYPTION_KEY`), `HttpOnly`, `SameSite=Lax`, restrito a `/api/auth/sso/`, 10 min.
- Ao final, o callback **não coloca tokens na URL**: grava um ticket de uso único (refresh token cifrado, cookie
  `SameSite=Strict`, 2 min) e redireciona para `/login?sso=complete`; o SPA chama `POST /api/auth/sso/session`, que
  rotaciona o refresh e devolve a mesma resposta do login local.
- Provedores em `sso_provider` (`V5`): chave única, `type` (`OIDC`, extensível), issuer, client id, **segredo cifrado**,
  escopos, `enabled`, `global` **ou** `tenant_id` (check no banco), `allowed_hosted_domain` (Google `hd`).
  Vínculos em `sso_identity` (`provider + sub → usuário`, único).
- **Sem auto-provisionamento**: primeiro login exige `email_verified` e um usuário existente com esse e-mail; os
  seguintes usam o `sub`. Recusas não revelam se o e-mail existe.
- A emissão da sessão reaproveita `AuthService` (mesmo caminho do login local: status do usuário,
  `TenantAccessService`, auditoria `LOGIN` com `sso=<chave>`, contador de logins). Provedor de tenant fixa o tenant da
  sessão; provedor global usa o tenant pedido no login ou o principal.
- Permissões: `SSO_MANAGE` (provedores dos tenants acessíveis) e `SSO_GLOBAL_MANAGE` (nível de plataforma) para criar,
  alterar, excluir ou mudar a flag de provedores globais.
- O callback passa pelo limitador de login existente (chave `sso:<chave>` + IP); cancelamento não conta como falha.

## Alternativas rejeitadas

| Opção | Motivo |
| --- | --- |
| `oauth2Login()` do Spring com sessão HTTP | exigiria sessão/sticky no auth-service; registros dinâmicos ficam mais complexos |
| Tokens no fragmento/query do redirect final | vazam em histórico, logs e `Referer` |
| Keycloak/IdP intermediário | mais um serviço para operar e fazer backup a cada recriação do ambiente |
| Auto-provisionamento por e-mail/domínio | decisão de produto: só usuários existentes nesta fase |
| Configuração de provedores por variáveis de ambiente | exigiria redeploy; não atende provedores por tenant |
| SAML | fora do escopo; os provedores-alvo suportam OIDC |

## Consequências

- `OLYMPUS_PUBLIC_URL` passa a ser crítico: precisa ser a origem real (HTTPS fixa em produção) e estar cadastrada no
  provedor como base da URI de redirecionamento.
- Segredos de provedores dependem de `OLYMPUS_ENCRYPTION_KEY`; restaurar com outra chave obriga a regravar os segredos.
- Backups antigos continuam restauráveis (tabelas novas ficam vazias).
- O limitador de login (e o do callback SSO) usa o IP resolvido pelo Tomcat com `server.forward-headers-strategy: native`, por isso um `X-Forwarded-For` forjado não contorna o limite. Ver `ClientAddress.java`.
- Novos tipos (ex.: Entra ID com particularidades de `iss` multi-tenant) entram como novo valor de `SsoProviderType`
  e um `switch` exaustivo em `SsoFlowService.usable`.
