# Olympus — Frontend (`frontend/`)

Console administrativo da plataforma Olympus (substituto da UI legacy em AngularJS/Bootstrap do Apolo). É uma Single Page Application servida por **nginx**, que também faz proxy de `/api/**` para o Spring Cloud Gateway garantindo origem única no navegador.

## Stack

| Camada | Tecnologia |
| --- | --- |
| Build / Dev | Vite 8 + React 19 + TypeScript 5.9 (strict, `tsc -b`) |
| Kit de UI | Mantine 9 (`core`, `hooks`, `form`, `notifications`, `modals`, `dates`) + `@tabler/icons-react` |
| Roteamento | `react-router-dom` 7 (data router, páginas com lazy loading) |
| Estado de servidor | `@tanstack/react-query` 5 |
| HTTP | `axios` (interceptor Bearer + refresh single-flight) |
| i18n | `i18next` + `react-i18next` + detector de idioma + `dayjs` |
| Testes e cobertura | `vitest` + `@vitest/coverage-v8` (thresholds: 90% linhas/statements/funções, 80% branches) |

## Estrutura de pastas

```text
src/
├── api/             cliente axios (auth + refresh), endpoints tipados e query keys
├── auth/            armazenamento de token, AuthProvider/useAuth, helpers de permissão e route guards
├── branding/        paletas claro/escuro, catálogo de 24 ícones e gerador dinâmico de favicon
├── components/      componentes compartilhados (DataTable, PageHeader, PermissionPicker, CustomFieldInput, AdSlot...)
├── features/        funcionalidades: auth, dashboard, users, groups, tenants, customFields, audit, modules, settings (+ backup), profile, errors
├── i18n/            configuração i18next + locales/<en|pt-BR>/<namespace>.json
├── layout/          AppShell, cabeçalho, barra lateral retrátil e mapa de ícones
├── modules-host/    hospedagem de iframe de módulos, ponte postMessage e namespaces i18n de módulos
├── theme.ts         fábrica de tema Mantine a partir do branding do tenant
└── router.tsx       rotas protegidas por permissão
```

## Execução

### Docker (padrão)

Iniciado automaticamente pelo `docker-compose.yml` da raiz na porta **`http://localhost:3000`**. Para rodar isolado:

```bash
docker build -t olympus/frontend ./frontend
docker run --rm -p 3000:80 -e GATEWAY_URL=http://host.docker.internal:8088 olympus/frontend
```

| Variável | Padrão | Observação |
| --- | --- | --- |
| `GATEWAY_URL` | `http://gateway:8080` | Alvo `proxy_pass` do nginx para `/api/` (sem barra final) |

O container escuta na porta `80`, expõe `GET /healthz` → `200 ok`, faz cache longo apenas para assets com hash e aplica `nosniff`, `Referrer-Policy`, `X-Frame-Options: SAMEORIGIN` e CSP (`frame-src 'self'`).

### Hot-reload local apontando para o backend em Docker

```bash
cd frontend
npm ci
VITE_API_PROXY=http://localhost:8088 npm run dev   # http://localhost:5173
```

Outros scripts úteis: `npm run typecheck`, `npm run lint`, `npm run test:coverage`, `npm run build`, `npm run audit`.

## Autenticação, i18n e Ponte de Módulos

- **Autenticação:** o `accessToken` fica somente em memória e o `refreshToken` em `localStorage`; requisições `401` disparam um único refresh sincronizado entre abas via Web Locks API, além de renovação proativa ~60s antes de expirar.
- **Idiomas:** `en` (padrão/fallback) e `pt-BR`. Um teste automatizado garante paridade 100% entre todas as chaves de `en` e `pt-BR`. Módulos registram seus próprios bundles no namespace `<moduleKey>`.
- **Configurações (`/settings`):** item **Administração → Configurações** da barra lateral, visível para root ou para quem tem `BACKUP_EXPORT`/`BACKUP_IMPORT` (`SETTINGS_PERMISSIONS` em `auth/permissions.ts`); `/backup` redireciona para lá. A seção **Backup e restauração** (`features/backup/BackupSection.tsx`) mostra o aviso de instabilidade do servidor antes de qualquer download e exige a frase digitada `RESTAURAR BACKUP` / `RESTORE BACKUP` (chave i18n `backup:restore.confirmPhrase`, comparação estrita, Enter bloqueado) antes do restore. Detalhes em [`docs/backup-restore.md`](../docs/backup-restore.md#2-usando-a-tela-backup-e-restauração).
- **Host de módulos (`iframe` + `postMessage`):** módulos ativos aparecem na barra lateral e abrem em `/m/<moduleKey>/<path>` com validação rigorosa de `event.source` e `event.origin`. Veja diagrama e eventos em [`docs/api-contract.md`](../docs/api-contract.md#ponte-de-ui-de-módulos-iframe--postmessage) e [`docs/adr/0003-module-ui-iframe-vs-module-federation.md`](../docs/adr/0003-module-ui-iframe-vs-module-federation.md).
