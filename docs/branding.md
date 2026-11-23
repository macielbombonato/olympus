# Branding por tenant

O branding visual do shell do Olympus (não dos módulos plugados) pertence ao **tenant**. Cada tenant possui seu próprio nome de aplicação, ícone e paleta de cores; não existe configuração global de branding.

---

## O que é configurável por tenant

| Configuração | Onde aparece | Limites e padrão |
| --- | --- | --- |
| Nome da aplicação (`appName`) | Logo no cabeçalho, tela de login e `document.title` (`{Página} · {Nome}` em páginas internas) | 1 a 40 caracteres, sem caracteres de controle. Padrão: `Olympus` |
| Ícone (`iconId`) | Marca ao lado do nome no cabeçalho, tela de login e **favicon** da aba do navegador | Um dos 24 IDs do catálogo abaixo. Padrão: `olympus` (templo) |
| Paleta de cores (`paletteId`) | Cores primárias/acento, tintura do cabeçalho e menu lateral nos modos **claro e escuro**, além da cor do favicon | `olympus`, `forest`, `sunset`, `slate`, `ocean`, `amber`, `violet` ou `crimson`. Padrão: `olympus` |

- A paleta é a única fonte de cores do shell. O alternador **claro / escuro** no cabeçalho permanece uma preferência individual do usuário.
- O favicon é gerado dinamicamente no navegador a partir do mesmo glifo do cabeçalho sobre um quadrado arredondado na cor primária da paleta e esquema ativo, atualizando sem recarregar a página.

---

## Onde alterar

Em **Administração → Tenants** (`/tenants`):

- **Novo tenant** → aba **Branding** → informe o nome, clique em um ícone da grade e escolha uma paleta → **Salvar** (`TENANT_CREATE`).
- Menu da linha **Editar** → aba **Branding** → altere nome / ícone / paleta → **Salvar** (`TENANT_EDIT`).

`rootuser` e grupos com `root` possuem essas permissões automaticamente. Ao salvar o tenant da sessão atual, toda a interface muda na hora; outros usuários do tenant recebem o novo visual no próximo refresh/`me`. A antiga rota `/branding` redireciona para `/tenants`.

---

## Qual branding é exibido em cada momento

| Situação | Branding aplicado |
| --- | --- |
| Usuário autenticado | Tenant da sessão (`Me.tenant.appName` / `paletteId` / `iconId`) |
| Troca de tenant (menu no cabeçalho ou tela de Tenants) | Novo tenant imediatamente a partir do `TokenResponse.user` |
| Recarregamento de aba autenticada | Cache local do último tenant até o `me` responder |
| Tela de login com chave de tenant informada (Avançado) | Branding do tenant digitado; chave desconhecida ou bloqueada retorna o padrão |
| Tela de login sem chave / após logout | Tenant padrão (`OLYMPUS_DEFAULT_TENANT`, `default`) |

---

## API (`auth-service` via gateway `/api/auth`)

| Método | Caminho | Acesso |
| --- | --- | --- |
| `GET` | `/api/auth/tenants/public/branding[?tenant={key}]` | **Público** (sem token): `{ "appName", "paletteId", "iconId" }`; `404` se tenant desconhecido ou bloqueado |
| `POST` | `/api/auth/tenants` | `TENANT_CREATE` (aceita `appName`, `paletteId`, `iconId` opcionais) |
| `PUT` | `/api/auth/tenants/{id}` | `TENANT_EDIT` (campos em branco mantêm o valor atual; valores inválidos retornam `400`) |

> Histórico de migrations: `V2__tenant_branding.sql` e `V3__tenant_icon.sql` no `auth-service`; a tabela antiga `branding` do `core-service` e a permissão `BRANDING_MANAGE` foram removidas em `V3__drop_branding.sql`.

---

## Catálogo de ícones (24 opções)

| Id | EN | PT-BR |
| --- | --- | --- |
| `olympus` | Temple | Templo *(padrão)* |
| `building` | Building | Prédio |
| `bolt` | Bolt | Raio |
| `leaf` | Leaf | Folha |
| `sun` | Sun | Sol |
| `moon` | Moon | Lua |
| `shield` | Shield | Escudo |
| `compass` | Compass | Bússola |
| `rocket` | Rocket | Foguete |
| `hexagon` | Hexagon | Hexágono |
| `waves` | Waves | Ondas |
| `mountain` | Mountain | Montanha |
| `star` | Star | Estrela |
| `flame` | Flame | Chama |
| `crown` | Crown | Coroa |
| `globe` | Globe | Globo |
| `anchor` | Anchor | Âncora |
| `diamond` | Diamond | Diamante |
| `atom` | Atom | Átomo |
| `droplet` | Droplet | Gota |
| `feather` | Feather | Pena |
| `spark` | Spark | Brilho |
| `key` | Key | Chave |
| `paw` | Paw | Pata |

---

## Paletas de cores

Todas as paletas garantem contraste mínimo **4,5:1** entre a cor primária clara e texto branco (validado por teste automatizado `palettes.test.ts`).

| Id | Nome (EN / PT-BR) | Primária Claro / Escuro | Acento Claro / Escuro | Cabeçalho Claro / Escuro |
| --- | --- | --- | --- | --- |
| `olympus` | Olympus / Olympus | `#1971c2` / `#4dabf7` | `#9c36b5` / `#da77f2` | Superfície padrão |
| `forest` | Forest / Floresta | `#237a36` / `#69db7c` | `#0b7285` / `#3bc9db` | `#eaf5ec` / `#13261a` |
| `sunset` | Sunset / Pôr do sol | `#c2410c` / `#ff922b` | `#c2255c` / `#f783ac` | `#fff1e6` / `#2e1a10` |
| `slate` | Slate / Ardósia | `#3d5a80` / `#8fb0d9` | `#0c8599` / `#66d9e8` | `#e9edf2` / `#1a2029` |
| `ocean` | Ocean / Oceano | `#0b7285` / `#3bc9db` | `#364fc7` / `#91a7ff` | `#e3f6f8` / `#102428` |
| `amber` | Amber / Âmbar | `#ad4e00` / `#fcc419` | `#862e9c` / `#e599f7` | `#fff4e0` / `#2a1e0c` |
| `violet` | Violet / Violeta | `#6741d9` / `#b197fc` | `#087f5b` / `#63e6be` | `#f3eefe` / `#1b1428` |
| `crimson` | Crimson / Carmesim | `#b42318` / `#ff6b6b` | `#ad4e00` / `#fcc419` | `#fdecea` / `#2a1212` |

Para adicionar uma nova paleta ou ícone: atualize `TenantBranding` + nova migration no `auth-service` e espelhe em `frontend/src/branding/` + arquivos i18n `branding.json`.
