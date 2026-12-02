# Contrato de API do Olympus

Todo tráfego de navegador passa por **uma única origem**: o nginx do `frontend` (`http://localhost:3000`) serve a SPA e faz proxy de `/api/**` para o **gateway** (`http://gateway:8080`, também acessível no host em `http://localhost:8088`).

| Prefixo público | Serviço de destino | Caminho reescrito |
| --- | --- | --- |
| `/api/auth/**` | `auth-service:8081` | `/**` |
| `/api/registry/**` | `registry-service:8082` | `/**` |
| `/api/core/**` | `core-service:8083` | `/**` |
| `/api/modules/{routePrefix}/**` | `baseUrl` do módulo (dinâmico via registry) | `/**` |

- **Autenticação:** `Authorization: Bearer <accessToken>` (JWT RS256). JWKS público: `GET /api/auth/.well-known/jwks.json`.
- **Erros (RFC 7807 `application/problem+json`):** `{ "type", "title", "status", "detail", "instance" }` (+ `errors: { campo: mensagem }` opcional em `400`).
- **Paginação (`PageResponse<T>`):** `{ "content": [...], "page": 0, "size": 20, "totalElements": 42, "totalPages": 3 }`. Endpoints paginados aceitam `?page=0&size=20&q=<busca>`.
- **Timestamps:** strings UTC ISO-8601.

---

## Claims do JWT de acesso

```json
{
  "iss": "olympus",
  "sub": "<userId uuid>",
  "aud": ["olympus"],
  "exp": 0,
  "iat": 0,
  "jti": "<uuid>",
  "username": "rootuser",
  "name": "Root User",
  "email": "root@olympus.local",
  "tenant": "default",
  "tid": "<tenant uuid>",
  "root": true,
  "perms": ["USER_LIST", "EXAMPLE_TASK_READ"],
  "groups": ["Root Group"],
  "locale": "pt-BR"
}
```

- `root: true` ignora checagens de permissão (usuário `rootuser` ou membro de grupo marcado `root`), mas **nunca** ignora o isolamento de tenant (`tid`).
- **Permissões efetivas** = união (permissões diretas do usuário + permissões de todos os grupos **ATIVOS** do usuário).

---

## `auth-service` (`/api/auth`)

| Método | Caminho | Autorização | Corpo / Notas | Resposta |
| --- | --- | --- | --- | --- |
| `POST` | `/auth/login` | público | `{ username, password, tenant? }` | `TokenResponse` |
| `POST` | `/auth/refresh` | público | `{ refreshToken }` — rotaciona o token; reutilizar um antigo revoga toda a família da sessão (`401`) | `TokenResponse` |
| `POST` | `/auth/logout` | público | `{ refreshToken }` — revoga a família da sessão | `204` |
| `POST` | `/auth/password/forgot` | público | `{ email }` — sempre `202` (envia e-mail ou registra link no log sem SMTP) | `202` |
| `POST` | `/auth/password/reset` | público | `{ token, newPassword }` | `204` |
| `POST` | `/auth/session/reissue` | autenticado | sem corpo — emite nova sessão no tenant atual após auto-movimentação de tenant | `TokenResponse` |
| `POST` | `/auth/switch-tenant` | autenticado | `{ tenantId }` — o destino precisa estar entre os tenants acessíveis do usuário (`403` caso contrário; root/`TENANT_MANAGER`: `404` desconhecido, `400` bloqueado) | `TokenResponse` |
| `GET` | `/me` | qualquer autenticado | — `401 Tenant access revoked` se o tenant da sessão deixou de ser acessível | `Me` |
| `GET` | `/me/tenants` | qualquer autenticado | tenants para os quais o usuário pode trocar, em ordem de árvore | `AccessibleTenant[]` |
| `PUT` | `/me` | qualquer autenticado | `{ name, email, mobile, locale, avatarFileId, tenantId? }` | `Me` |
| `POST` | `/me/password` | qualquer autenticado | `{ currentPassword, newPassword }` | `204` |
| `GET` | `/.well-known/jwks.json` | público | chaves públicas RSA para validação de JWT | JWKS |
| `GET` | `/tenants/public/branding[?tenant={key}]` | público | branding para tela de login (`404` se desconhecido/bloqueado) | `Branding` |

`TokenResponse` = `{ accessToken, refreshToken, tokenType: "Bearer", expiresIn, user: Me }`

`Me` = `{ id, username, name, email, mobile, locale, avatarFileId, root, permissions, groups: [{id, name}], tenant: {id, key, name, appName, paletteId, iconId, showAds, adClient, adSlot, analyticsId}, signInCount, lastSignInAt, lastSignInIp }`

`AccessibleTenant` = `{ id, key, name, appName, paletteId, iconId, parentTenantId, depth, home, current }`

`login` com `tenant` aceita qualquer tenant acessível ao usuário (não só o principal); sem `tenant`, entra no tenant principal. `refresh` para um tenant que deixou de ser acessível revoga a família e responde `401`. Regras completas em [tenants.md](tenants.md).

### Login único (SSO OIDC) — `/sso`

Guia completo em [sso.md](sso.md); decisão em [ADR 0014](adr/0014-sso-oidc-providers.md). Respostas com
`Cache-Control: no-store`.

| Método | Caminho | Autorização | Corpo / Notas | Resposta |
| --- | --- | --- | --- | --- |
| `GET` | `/sso/public/providers[?tenant={key}]` | público | provedores **ativos**: globais + os do tenant informado (se ativo); ordenados pelo nome | `PublicSsoProvider[]` |
| `GET` | `/sso/{key}/start[?tenant={key}]` | público | `302` para o provedor + cookie cifrado do fluxo (state, nonce, PKCE). `tenant` só vale para provedor global. Erro → `302 /login?sso_error=<código>` | `302` |
| `GET` | `/sso/{key}/callback` | público | chamado pelo provedor (`code`, `state` ou `error`). Sucesso → `302 /login?sso=complete` + cookie de ticket (`HttpOnly`, 2 min); falha → `302 /login?sso_error=<código>`. Passa pelo limitador de login (`sso:<key>` + IP) | `302` |
| `POST` | `/sso/session` | público (cookie de ticket) | troca o ticket de uso único por uma sessão e apaga o cookie; ticket ausente/inválido → `401` | `TokenResponse` |
| `GET` | `/sso/providers` | `SSO_MANAGE` | provedores globais + os dos tenants acessíveis ao operador | `SsoProvider[]` |
| `GET` | `/sso/providers/{id}` | `SSO_MANAGE` | `404` se o provedor não é visível ao operador | `SsoProvider` |
| `POST` | `/sso/providers` | `SSO_MANAGE` (+ `SSO_GLOBAL_MANAGE` se `global`) | `SsoProviderRequest`; `409` chave duplicada; `403` tenant inacessível ou global sem permissão | `SsoProvider` |
| `PUT` | `/sso/providers/{id}` | `SSO_MANAGE` (+ `SSO_GLOBAL_MANAGE` para provedor global ou para mudar `global`) | `clientSecret` em branco mantém o segredo atual | `SsoProvider` |
| `DELETE` | `/sso/providers/{id}` | `SSO_MANAGE` (+ `SSO_GLOBAL_MANAGE` se global) | remove também os vínculos (`sso_identity`) | `204` |

`PublicSsoProvider` = `{ key, displayName, startUrl }` (`startUrl` absoluto a partir da origem: `/api/auth/sso/{key}/start[?tenant=]`)

`SsoProviderRequest` = `{ key, type: "OIDC", displayName, issuerUri, clientId, clientSecret?, scopes?, enabled, global, tenantId?, allowedHostedDomain? }` — `tenantId` obrigatório quando `global=false` (`400`) e ignorado quando `global=true`; `issuerUri` `https` (sem query/fragmento); chaves reservadas: `providers`, `public`, `session`.

`SsoProvider` = `{ id, key, type, displayName, issuerUri, clientId, clientSecretSet, scopes, enabled, global, tenantId, tenantKey, tenantName, allowedHostedDomain, redirectUri, editable, createdAt, updatedAt }` — o segredo **nunca** é devolvido.

Códigos de `sso_error`: `cancelled`, `invalid_request`, `provider_unavailable`, `email_not_verified`, `not_allowed`, `rate_limited`.

### Usuários — `/users`

Permissões: `USER_LIST`, `USER_VIEW`, `USER_CREATE`, `USER_EDIT`, `USER_REMOVE`, `USER_LOCK`. Usuários são filtrados pelo tenant do chamador, exceto quando possui `USER_VIEW_ALL_DATA` (habilita `?allTenants=true`).

| Método | Caminho | Corpo / Resposta |
| --- | --- | --- |
| `GET` | `/users?page&size&q&allTenants` | `PageResponse<User>` |
| `GET` | `/users/{id}` | `User` |
| `POST` | `/users` | `{ username, name, email, mobile?, password, locale?, groupIds, permissions, tenantId?, tenantIds? }` → `User` |
| `PUT` | `/users/{id}` | `{ name, email, mobile?, locale?, groupIds, permissions, avatarFileId?, tenantId?, tenantIds? }` → `User` |
| `PUT` | `/users/{id}/password` | `{ newPassword }` → `204` (`USER_EDIT`) |
| `PATCH` | `/users/{id}/lock` / `/users/{id}/unlock` | `User` (`USER_LOCK`) |
| `DELETE` | `/users/{id}` | `204` (`rootuser` não pode ser excluído nem bloqueado) |

#### Movimentação de usuário entre tenants

Informar `tenantId` diferente do atual em `PUT /users/{id}` (ou em `PUT /me` no próprio perfil) move o usuário para o tenant de destino:
- Em `PUT /users/{id}` exige **`TENANT_LIST` e `TENANT_EDIT`** (root ignora); destino precisa existir (`404`) e estar efetivamente ativo — ele e todos os mestres `ACTIVE` (`400`).
- Grupos e permissões diretas são preservados; todos os refresh tokens do usuário movido são revogados e o evento é auditado como `MOVE_TENANT`.
- Após mover a si próprio via `PUT /me`, o cliente chama `POST /auth/session/reissue` para obter novo token no novo tenant (`SESSION_REISSUE`).
- O tenant principal antigo sai dos tenants autorizados (a menos que venha em `tenantIds`); o novo entra.

#### Tenants autorizados (`tenantIds`)

`User` inclui `tenantIds` (autorizados diretamente, principal incluído) e `tenants: [{ id, key, name }]`. Em `POST`/`PUT`, `tenantIds` substitui o conjunto (o principal é sempre mantido; omitido = sem alteração):
- Alterar o conjunto exige **`TENANT_LIST` e `TENANT_EDIT`** (root ignora; `403`). Tenant desconhecido → `400`; tenant **novo** que não esteja efetivamente ativo → `400` (um já concedido pode ser mantido).
- Remover um tenant revoga todos os refresh tokens do usuário; o evento é auditado como `TENANT_ACCESS`.
- Filhos de um tenant autorizado são herdados e não aparecem em `tenantIds`.

### Grupos — `/groups`

Permissões: `GROUP_LIST`, `GROUP_CREATE`, `GROUP_EDIT`, `GROUP_REMOVE`.

| Método | Caminho | Corpo / Resposta |
| --- | --- | --- |
| `GET` | `/groups?page&size&q` | `PageResponse<Group>` |
| `GET` | `/groups/all` | `Group[]` |
| `GET` | `/groups/{id}` | `Group` |
| `GET` | `/groups/{id}/members` | `User[]` |
| `POST` / `PUT` `/{id}` | `/groups` | `{ name, description, permissions }` |
| `PATCH` | `/groups/{id}/lock` / `/unlock` | `Group` |
| `DELETE` | `/groups/{id}` | `204` (`Root Group` é protegido) |

> **Trava contra escalação de privilégios:** usuários não-root só podem conceder a grupos ou usuários permissões que eles próprios já possuem.

### Tenants — `/tenants`

Permissões: `TENANT_LIST`, `TENANT_CREATE`, `TENANT_EDIT`, `TENANT_REMOVE`; `TENANT_MANAGER` permite entrar em **qualquer** tenant efetivamente ativo (sem ele, só nos tenants acessíveis — ver [tenants.md](tenants.md)).

| Método | Caminho | Notas |
| --- | --- | --- |
| `GET` | `/tenants?page&size&q` | Paginado em ordem de árvore (mestre seguido dos filhos, alfabético), ativos e bloqueados — administração |
| `GET` | `/tenants/all` | `Tenant[]` **somente efetivamente ATIVOS**, em ordem de árvore (seletores) |
| `GET` | `/tenants/{id}` | `Tenant` |
| `POST` / `PUT` `/{id}` | `/tenants` | Campos de branding (`appName`, `paletteId`, `iconId`), SMTP (`smtpPassword` write-only), analytics/ads, `parentTenantId` (opcional; `null` = sem mestre; `400` para mestre inexistente, auto-referência, ciclo ou mestre no tenant padrão) |
| `PATCH` | `/tenants/{id}/lock` / `/unlock` | `Tenant` |
| `DELETE` | `/tenants/{id}` | `204` (tenant `default` não pode ser excluído; mestre com filhos → `409`) |

`Tenant` inclui, além dos campos editáveis: `effectiveStatus` (`LOCKED` se o tenant ou algum mestre estiver bloqueado), `parentTenantId`, `parentTenantName`, `blockedByTenantName`, `depth`, `childCount`, `defaultTenant`. Bloquear um mestre revoga as sessões de toda a subárvore. O branding público pré-login responde `404` para tenants efetivamente bloqueados e não expõe a hierarquia.

---

## `registry-service` (`/api/registry`)

| Método | Caminho | Permissão | Notas |
| --- | --- | --- | --- |
| `GET` | `/modules` | `MODULE_LIST` | `Module[]` |
| `GET` | `/modules/{id}` | `MODULE_LIST` | `Module` |
| `POST` | `/modules/manifest-preview` | `MODULE_MANAGE` | `{ baseUrl }` → busca `{baseUrl}/.well-known/module-manifest` |
| `POST` / `PUT` `/{id}` | `/modules` | `MODULE_MANAGE` | Se `importManifest: true`, preenche metadados direto do manifest |
| `PATCH` | `/modules/{id}/enable` / `/disable` | `MODULE_MANAGE` | Habilita/desabilita módulo |
| `POST` | `/modules/{id}/refresh-manifest` | `MODULE_MANAGE` | Relê permissões, menu e i18n do módulo |
| `POST` | `/modules/{id}/health-check` | `MODULE_MANAGE` | Atualiza `healthStatus` (`UP`/`DOWN`) |
| `DELETE` | `/modules/{id}` | `MODULE_MANAGE` | Remove registro e rota dinâmica |
| `GET` | `/permissions` | qualquer autenticado | Catálogo completo (`core` + módulos) |
| `GET` | `/ui/modules` | qualquer autenticado | Módulos ativos e menus filtrados pelas permissões do chamador + `i18n` |
| `GET` | `/internal/routes` | `X-Internal-Key` | Consumido pelo gateway (bloqueado externamente com `404`) |

### Formato do Manifest (`GET /.well-known/module-manifest`)

```json
{
  "key": "example",
  "name": "Example Tasks",
  "version": "1.0.0",
  "description": "Demo plugin",
  "routePrefix": "example",
  "healthPath": "/actuator/health",
  "ui": { "url": "/api/modules/example/ui/index.html", "icon": "checklist" },
  "menu": [
    { "label": "Tasks", "labelKey": "menu.tasks", "path": "tasks", "icon": "list-check", "permission": "EXAMPLE_TASK_READ" }
  ],
  "permissions": [
    { "key": "EXAMPLE_TASK_READ", "description": "Read tasks" }
  ],
  "publicPaths": ["/ui/**", "/.well-known/**", "/actuator/health"],
  "i18n": {
    "en": { "menu": { "tasks": "Tasks" } },
    "pt-BR": { "menu": { "tasks": "Tarefas" } }
  }
}
```

Todas as permissões declaradas no manifest devem iniciar com `<KEY_MAIÚSCULA>_` (ex.: `BILLING_`).

Campos opcionais do **contrato de backup** (ver [backup-restore.md §9](backup-restore.md#9-contrato-de-backup-para-módulos)):
`"capabilities": ["backup"]` e/ou `"backup": { "exportPath": "/internal/olympus/backup/export", "importPath": "/internal/olympus/backup/import" }`
(os caminhos precisam começar com `/internal/`).

| Campo | Tipo | Regra |
| --- | --- | --- |
| `capabilities` | `string[]` (opcional; ausente = `[]`) | cada item `^[a-z][a-z0-9-]{1,39}$`; hoje o único valor reconhecido é `backup` — valores desconhecidos são ignorados |
| `backup` | objeto (opcional) | `exportPath` / `importPath` em `^/internal/…`, sem `..`, diferentes entre si e fora de `publicPaths`; só `capabilities: ["backup"]` usa os caminhos padrão |

O SDK gera esses campos com `ModuleManifest.builder()…backup()` (manifests antigos, sem os campos, continuam válidos). O
registry valida os caminhos ao cadastrar/atualizar o módulo (`manifest-preview`, criar, `refresh-manifest`) e
responde `502` se a capability `backup` vier com caminhos fora de `/internal/`.

| Método | Caminho (registry) | Autorização | Notas |
| --- | --- | --- | --- |
| `GET` | `/internal/modules?withBackup=true` | `X-Internal-Key` | Módulos com `healthStatus` e a capability de backup lida do manifest (usado pelo core-service) |
| `POST` | `/internal/modules/health-check` | `X-Internal-Key` | Revalida a saúde de todos os módulos (após um restore) |

---

## `core-service` (`/api/core`)

- **Auditoria (`AUDIT_LIST`):** `GET /audit?page&size&q&entity&action&tenant` → `PageResponse<AuditEvent>`; `POST /internal/audit` (`X-Internal-Key`) para publicação assíncrona dos serviços da plataforma.
- **Arquivos:** `POST /files` (multipart: `file`, `entity`, `entityId`, `publicRead`), `GET /files?entity&entityId`, `GET /files/{id}`, `GET /files/{id}/content`, `DELETE /files/{id}`. Permite upload com `FILE_UPLOAD` ou alteração do próprio avatar (`entity=user&entityId=<self>`).
- **Campos customizados (`CUSTOM_FIELD_MANAGE`):** `GET /custom-fields`, `POST / PUT /{id} / DELETE /custom-fields`, `GET/PUT /custom-fields/values/{userId}`. Tipos suportados: `TEXT`, `TEXTAREA`, `NUMBER`, `DATE`, `CHECKBOX`, `SELECT`, `SELECT_MULTIPLE`, `RADIO`.

### Backup e restauração — `/backups`

Nível de plataforma (todos os tenants). Detalhes, formato do arquivo e códigos de erro: [backup-restore.md](backup-restore.md).
Erros trazem `code` no `problem+json` (`WRONG_PASSWORD`, `CHECKSUM_MISMATCH`, `SCHEMA_TOO_NEW`… → `422`; `TOO_LARGE` → `413`; `BUSY` → `409`; limite por usuário → `429`; `SERVICE_UNAVAILABLE` → `502`; `STORAGE_UNAVAILABLE` → `503` quando o diretório de backups não tem escrita, caso em que `GET /backups/overview` também traz `storageError`).

| Método | Caminho | Permissão | Corpo / Notas | Resposta |
| --- | --- | --- | --- | --- |
| `GET` | `/backups/overview` | `BACKUP_EXPORT` ou `BACKUP_IMPORT` | limites, retenção, job em andamento e módulos com/sem suporte a backup | `Overview` |
| `GET` | `/backups` | `BACKUP_EXPORT` ou `BACKUP_IMPORT` | backups armazenados (mais novo primeiro) | `BackupFile[]` |
| `POST` | `/backups` | `BACKUP_EXPORT` | `{ password?, includeFiles?, includeModules? }` (senha ≥ 12 caracteres; vazia = sem criptografia) | `202 Job` |
| `POST` | `/backups/{id}/download-ticket` | `BACKUP_EXPORT` | ticket de uso único (2 min) | `{ url, expiresAt }` |
| `GET` | `/backups/{id}/download?ticket=` | o ticket (sem Bearer) | streaming do `.zip`/`.zip.enc` | arquivo |
| `DELETE` | `/backups/{id}` | `BACKUP_EXPORT` | — | `204` |
| `POST` | `/backups/uploads` | `BACKUP_IMPORT` | corpo **bruto** `application/octet-stream` + header `X-Backup-File-Name` (URL-encoded); limite `OLYMPUS_BACKUP_MAX_UPLOAD` | `201 Upload` |
| `DELETE` | `/backups/uploads/{uploadId}` | `BACKUP_IMPORT` | — | `204` |
| `POST` | `/backups/restore` | `BACKUP_IMPORT` | `{ source: "UPLOAD"\|"STORED", id, password?, dryRun (padrão true), confirmation: "RESTORE" se dryRun=false }` | `202 Job` |
| `GET` | `/backups/jobs` · `/backups/jobs/{id}` | `BACKUP_EXPORT` ou `BACKUP_IMPORT` | progresso (`steps`, `progress` 0–100) e relatório (`report`) | `Job[]` · `Job` |
| `POST` | `/internal/backups` | `X-Internal-Key` | export **síncrono** para automação (CronJob) | `200 Job` / `500 Job` |
| `GET` | `/internal/backups/{id}/download` | `X-Internal-Key` | arquivo | arquivo |

Endpoints internos usados pela orquestração (todos `X-Internal-Key`, bloqueados no gateway):
`GET /internal/backup/info`, `GET /internal/backup/export` (NDJSON) e `POST /internal/backup/import?dryRun=` em
auth/registry; `POST /internal/service-tokens` no auth (`{ audience: "module:<key>", scope: "backup:export"|"backup:import" }`
→ token de serviço de 15 min, recusado por toda a plataforma e pelo gateway).

---

## Catálogo de permissões core

`USER_LIST`, `USER_VIEW`, `USER_CREATE`, `USER_EDIT`, `USER_REMOVE`, `USER_LOCK`, `USER_VIEW_ALL_DATA`,
`GROUP_LIST`, `GROUP_CREATE`, `GROUP_EDIT`, `GROUP_REMOVE`,
`TENANT_LIST`, `TENANT_CREATE`, `TENANT_EDIT`, `TENANT_REMOVE`, `TENANT_MANAGER`,
`MODULE_LIST`, `MODULE_MANAGE`, `AUDIT_LIST`, `CUSTOM_FIELD_MANAGE`, `FILE_UPLOAD`, `SSO_MANAGE`.

Nível de plataforma (não concedidas automaticamente a nenhum grupo; root sempre tem acesso):
`BACKUP_EXPORT`, `BACKUP_IMPORT`, `SSO_GLOBAL_MANAGE`.

---

## Ponte de UI de módulos (`iframe + postMessage`)

O shell renderiza módulos ativos em `/m/{moduleKey}/{path}` dentro de `<iframe src="{uiUrl}#/{path}">`:

- **Módulo → Host:** `{ type: "olympus:ready" }` · `{ type: "olympus:token-request" }` · `{ type: "olympus:navigate", path, scope? }` · `{ type: "olympus:notify", level: "info"|"error"|"success", message }`.
- **Host → Módulo:** `{ type: "olympus:context", token, user: Me, locale, colorScheme: "light"|"dark", apiBase: "/api/modules/{routePrefix}", path }`, reenviado após `ready`, em rotações de token e ao mudar idioma, tema ou rota.

O host só aceita mensagens cuja origem (`event.origin`) e `event.source` coincidam exatamente com a origem e janela do iframe do módulo.
