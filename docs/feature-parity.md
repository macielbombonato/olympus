# Paridade funcional: Apolo → Olympus

Inventário comparativo entre o projeto original [macielbombonato/apolo](https://github.com/macielbombonato/apolo) (Java 8 / Spring MVC + AngularJS) e a plataforma **Olympus**.

Legenda: ✅ migrado · ➕ migrado e evoluído · 🔁 substituído por equivalente moderno · ❌ não migrado (com justificativa)

---

## Autenticação e contas

| Apolo | Olympus | Status |
| --- | --- | --- |
| `POST /login` com sessão/coluna `token` em `User` | `POST /api/auth/auth/login` → JWT RS256 de acesso + refresh token opaco | 🔁 |
| Logout | `POST /api/auth/auth/logout` revoga toda a família do refresh token | ➕ |
| Senha com Spring Security encoder | BCrypt (força 12) + rate limit por usuário+IP (429 + `Retry-After`) | ➕ |
| Esqueci minha senha (`forgot-password`) | `POST /auth/password/forgot` + `/reset`, token único com hash e expiração (envia e-mail ou registra no log sem SMTP) | ✅ |
| Estatísticas de login (`signInCount`, IPs/datas) | Mesmos campos em `app_user`, exibidos no dashboard e perfil | ✅ |
| Wizard de instalação inicial | `RootSeeder`: cria tenant padrão, `Root Group`, `rootuser` (`OLYMPUS_ROOT_PASSWORD`), `Administrators` e `Users` | 🔁 |
| Permissão `ADMIN` / `UserStatus.ADMIN` | Flag `root` no usuário e em `Root Group` → claim `root` no JWT (ignora permissões, nunca tenant) | 🔁 |
| Página `/me` | `/profile`: dados pessoais, avatar, idioma, senha, campos customizados e auto-movimentação de tenant | ➕ |
| — | Rotação de refresh token com detecção de reuso, JWKS público e `switch-tenant` | ➕ |
| — | Login único OIDC (Google, Okta, Salesforce) com provedores globais ou por tenant, só para usuários existentes ([sso.md](sso.md)) | ➕ |

---

## Usuários, grupos e permissões

| Apolo | Olympus | Status |
| --- | --- | --- |
| CRUD de usuários + listar todos | `/api/auth/users` paginado, busca, `?allTenants=true` com `USER_VIEW_ALL_DATA` | ✅ |
| Bloqueio/desbloqueio (`lock` / `unlock`) | `PATCH /users/{id}/lock` e `/unlock` (`USER_LOCK`) | ✅ |
| Foto do usuário | Storage no `core-service` (`/api/core/files`) + `avatarFileId` | 🔁 |
| `UserStatus` ACTIVE/LOCKED | `RecordStatus` ACTIVE/LOCKED em usuários, grupos e tenants | ✅ |
| CRUD de grupos de permissão | `/api/auth/groups` + lista de membros + lock/unlock | ✅ |
| Permissões apenas via grupos | Permissões por grupos **e** diretas no usuário (união efetiva; ADR 0004) | ➕ |
| Enum `Permission` (`PERMISSION_GROUP_*`, `USER_MANAGER`) | `CorePermission` (`GROUP_*`, `USER_EDIT`/`USER_LOCK`, `MODULE_*`, `AUDIT_LIST`, `CUSTOM_FIELD_MANAGE`, `FILE_UPLOAD`) | ✅ |
| `StaticController` | `GET /api/registry/permissions` (catálogo dinâmico core + módulos) | 🔁 |
| — | Proteção contra escalação de privilégio (não-root só concede o que possui) | ➕ |
| — | Permissões declaradas por módulos via manifest | ➕ |

---

## Multi-tenancy (Tenants)

| Apolo | Olympus | Status |
| --- | --- | --- |
| CRUD de tenants (`url`, `name`, `theme`, `status`) | `/api/auth/tenants` (`key`, `name`, `appName`, `paletteId`, `iconId`, `status`), lock/unlock | ✅ |
| Troca de tenant (`changeTenant`) | `POST /auth/switch-tenant` para qualquer tenant acessível (autorizados em `user_tenant` ∪ descendentes, efetivamente ativos; todos para root/`TENANT_MANAGER`; `403` fora disso) e movimentação de tenant principal (`TENANT_LIST` + `TENANT_EDIT`) | ➕ |
| — | Hierarquia mestre → filhos (`parent_tenant_id`): acesso ao mestre herda os filhos; mestre bloqueado bloqueia os filhos (status efetivo, sem alterar o status próprio) | ➕ |
| Rotas com prefixo de tenant na URL | Tenant carregado no JWT (`tenant`/`tid`) | 🔁 |
| Tema por tenant | Branding por tenant (`appName`, 8 paletas claro/escuro, 24 ícones, favicon dinâmico e endpoint público pré-login) | ➕ |
| SMTP por tenant | Mesmos campos com senha criptografada via AES-256-GCM (`OLYMPUS_ENCRYPTION_KEY`) | ✅ |
| AdSense / Analytics por tenant | `showAds`, `adClient`, `adSlot` e `analyticsId` | ✅ |

---

## Serviços de plataforma e interface

| Apolo | Olympus | Status |
| --- | --- | --- |
| Auditoria (`AuditLog`) | `core-service` com publicação assíncrona (`HttpAuditPublisher`) + tela `/audit` com filtros | ➕ |
| Upload/download de arquivos | `core-service` `/files` com allow-list de content-type, volume persistente e leitura pública/autenticada | ✅ |
| Campos customizados de usuário | `core-service` `/custom-fields` (incl. `NUMBER`, `DATE`, `CHECKBOX`, obrigatório, ordem e validação server-side) | ➕ |
| AngularJS + Bootstrap | React 19 + Vite 8 + TypeScript + Mantine 9 (claro/escuro, barra retrátil) | 🔁 |
| i18n (`pt_BR`) | `react-i18next`: `en` (padrão) e `pt-BR` com cobertura total + namespaces dinâmicos de módulos | ✅ |
| — | Registro de módulos em runtime, saúde periódica e hospedagem por iframe | ➕ |

---

## Recursos não migrados e justificativas

| Recurso do Apolo | Motivo |
| --- | --- |
| **Provedor Mandrill** | Serviço descontinuado/pago; SMTP padrão cobre o caso (ou pode ser criado como módulo específico) |
| **Espanhol (`es_ES`)** | O Apolo continha apenas o valor no enum sem traduções completas; o Olympus entrega `en` e `pt-BR` completos (adicionar `es` é documentado em `frontend/README.md`) |
| **Configuração Facebook OAuth** | Existia apenas leitura de variáveis sem fluxo funcional; o Olympus oferece SSO corporativo OIDC ([sso.md](sso.md)), sem login social do Facebook |
| **Slots extras de AdSense (2 e 3)** | Um slot configurável atende ao layout atual |
| **Scripts legados de Tomcat/Travis** | Substituídos por containers Docker, Compose v2, Kustomize e GitHub Actions |
| **Colunas `sessionId` / `remember me`** | Substituídos por JWT de curta duração + refresh tokens com rotação |
