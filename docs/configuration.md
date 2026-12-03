# Referência de configuração

Todos os serviços seguem configuração estrita via variáveis de ambiente (12-factor). Valores definidos nos `application.yml` e `.env.example` são exclusivamente **defaults de desenvolvimento** — em `SPRING_PROFILES_ACTIVE=prod`, o `auth-service` e o `gateway` recusam subir se segredos obrigatórios estiverem ausentes ou com valores padrão de dev.

> Para a matriz completa de **Secret vs ConfigMap**, todas as propriedades derivadas do código (`*Properties.java`) e valores sugeridos para **Google Kubernetes Engine (GKE)**, veja [`docs/environment-variables.md`](environment-variables.md).

---

## Arquivos `.env` e modelos disponíveis no repositório

| Modelo versionado | Destino local (gitignored) | Onde é usado |
| --- | --- | --- |
| [`.env.example`](../.env.example) | `.env` | Stack principal da plataforma (`docker-compose.yml` da raiz) |
| [`quality/sonarqube/.env.example`](../quality/sonarqube/.env.example) | `quality/sonarqube/.env` | SonarQube local (`docker-compose.yml`, `bootstrap.sh`, `analyze.sh`) |
| [`quality/security/runtime/.env.example`](../quality/security/runtime/.env.example) | `quality/security/runtime/.env` | Scans DAST / runtime contra `localhost:3000` e `localhost:8088` |
| [`k8s/overlays/dev/secrets.env.example`](../k8s/overlays/dev/secrets.env.example) | `k8s/overlays/dev/secrets.env` | Overlay Kubernetes `dev` |
| [`k8s/overlays/prod/secrets.env.example`](../k8s/overlays/prod/secrets.env.example) | `k8s/overlays/prod/secrets.env` | Overlay Kubernetes `prod` (junto com `jwt-private-key.pem`) |
| [`k8s/overlays/cloudsql/secrets.env.example`](../k8s/overlays/cloudsql/secrets.env.example) | `k8s/overlays/cloudsql/secrets.env` | Overlay Kubernetes `cloudsql` (GKE + Cloud SQL Auth Proxy + `jwt-private-key.pem`) |
| `templates/module/.env.example` | `.env` *(no repo de cada módulo)* | Banco exclusivo, `GITHUB_TOKEN`/`MAVEN_SETTINGS_FILE` e `OLYMPUS_SDK_VERSION` |
| `templates/module/k8s/db-secrets.env.example` | `k8s/db-secrets.env` *(no repo do módulo)* | Credenciais do banco do módulo no Kubernetes |

---

## Imagens, portas e probes de saúde

| Serviço | Imagem Docker | Porta container / host | Liveness / Readiness |
| --- | --- | --- | --- |
| `postgres` | `postgres:17-alpine` | `5432` / **`5434`** | `pg_isready` + verificação dos 3 bancos |
| `auth-service` | `olympus/auth-service` | `8081` / — | `/actuator/health/liveness`, `/actuator/health/readiness` |
| `registry-service` | `olympus/registry-service` | `8082` / — | idem |
| `core-service` | `olympus/core-service` | `8083` / — | idem |
| `gateway` | `olympus/gateway` | `8080` / **`8088`** | idem |
| `frontend` | `olympus/frontend` (nginx sem root, uid 101) | `8080` / **`3000`** | `GET /healthz` |
| Módulo externo (`<key>-module`) | `olympus/<key>-module` | `8090+` / — *(somente via gateway)* | `/actuator/health/liveness`, `/actuator/health/readiness` |
| `mock-oidc` *(só dev, profile `mock-oidc`)* | `olympus/mock-oidc:local` (build de `docker/mock-oidc`, Node, não root) | `OLYMPUS_MOCK_OIDC_PORT` (padrão `9099`) dentro **e** no host, só `127.0.0.1` | `GET /isalive` ([sso.md](sso.md#teste-local-com-o-mock-oidc)) |
| SonarQube (opcional) | `sonarqube:26.11.0.134175-community` | `9000` / **`SONAR_HOST_PORT`** (padrão `9000`) | `/api/system/status` |

Bancos na instância Postgres da plataforma: `olympus_auth`, `olympus_registry`, `olympus_core`. Cada módulo possui seu próprio Postgres isolado em `<key>-private`.

---

## Variáveis compartilhadas da plataforma

| Variável | Usada por | Padrão dev | Observações |
| --- | --- | --- | --- |
| `POSTGRES_USER` / `POSTGRES_PASSWORD` | `postgres`, `auth`, `registry`, `core` | `olympus` / `olympus` | **Segredo** |
| `POSTGRES_HOST_PORT` | `postgres` | `5434` | Porta exposta no host para ferramentas DB locais |
| `POSTGRES_BIND` | `postgres` | `127.0.0.1` | Interface onde a porta do Postgres é publicada (apenas loopback por padrão; `0.0.0.0` expõe o banco na rede) |
| `DB_URL` | `auth`, `registry`, `core` | `jdbc:postgresql://postgres:5432/olympus_<svc>` | |
| `DB_USERNAME` / `DB_PASSWORD` | `auth`, `registry`, `core` | `olympus` / `olympus` | **Segredo** |
| `OLYMPUS_INTERNAL_KEY` | `auth`, `registry`, `core`, `gateway` | `dev-internal-key-change-me` | **Segredo** — header `X-Internal-Key` (`openssl rand -hex 32`) |
| `OLYMPUS_JWKS_URI` | `registry`, `core`, `gateway`, módulos | `http://auth-service:8081/.well-known/jwks.json` | |
| `OLYMPUS_ISSUER` | todos os backends e módulos | `olympus` | Claim `iss` validada nos tokens |
| `OLYMPUS_CORE_URL` | `auth`, `registry`, `gateway` | `http://core-service:8083` | Publicação de auditoria e proxy |
| `SPRING_PROFILES_ACTIVE` | todos | — | Use `prod` em ambientes compartilhados/produção |
| `OLYMPUS_ENV` | `mock-oidc-guard` (Compose) | `local` no `.env.example`; vazio se não definido | Tipo de ambiente. O mock OIDC só inicia com exatamente `local`; `.env.gcp.example` define `production`. Não é lida pelos serviços Java |
| `OLYMPUS_MOCK_OIDC_ENABLED` | `mock-oidc-guard` | `false` | Segundo portão do mock (além do profile `mock-oidc`): precisa ser `true` |
| `OLYMPUS_MOCK_OIDC_PORT` | `mock-oidc` | `9099` | Porta do mock no host (`127.0.0.1`) e dentro do container; faz parte do issuer `http://mock-oidc:<porta>/default` |
| `OLYMPUS_MOCK_OIDC_SESSION_PROVIDER` | `mock-oidc` | `none` | `none` (login local), `okta` ou `google`: o navegador verifica a sessão ativa no provedor real antes de entrar ([sso.md](sso.md#teste-local-com-o-mock-oidc)) |
| `OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN` | `mock-oidc` | — | Domínio (ex.: `empresa.com`): qualquer pessoa desse domínio já cadastrada no Olympus e com sessão ativa no Okta/Google entra, digitando o e-mail na tela do mock |
| `OLYMPUS_MOCK_OIDC_EMAIL` | `mock-oidc` | — | E-mail fixo com que o mock entra (em `okta`/`google` defina este ou o domínio; com domínio vira só valor sugerido) |
| `OLYMPUS_MOCK_OIDC_OKTA_URL` | `mock-oidc` | — | URL https da org Okta (modo `okta`) |
| `OLYMPUS_MOCK_OIDC_GOOGLE_HD` | `mock-oidc` | — | Domínio Workspace emitido no claim `hd` (vazio = Gmail) |
| `OLYMPUS_MOCK_OIDC_SESSION_FALLBACK` | `mock-oidc` | `confirm` | `confirm` mostra a confirmação manual na 2ª tentativa; `deny` recusa |
| `OLYMPUS_MOCK_OIDC_EMAIL_VERIFIED` | `mock-oidc` | `true` | Valor de `email_verified` no token do mock |
| `COMPOSE_PROFILES` | Compose | — | `mock-oidc` liga o mock sem `--profile` (só dev; ver [sso.md](sso.md#teste-local-com-o-mock-oidc)) |

---

## `auth-service`

| Variável | Padrão dev | Observações |
| --- | --- | --- |
| `OLYMPUS_ROOT_PASSWORD` | `Olympus#Dev2026` *(apenas dev)* | Senha inicial do `rootuser` no primeiro boot; **obrigatória** em `prod` |
| `OLYMPUS_ROOT_EMAIL` | `root@olympus.local` | |
| `OLYMPUS_DEFAULT_TENANT` | `default` | Chave do tenant inicial |
| `OLYMPUS_JWT_PRIVATE_KEY` | — | Chave privada RSA PKCS#8 PEM. Se vazia em dev, é gerada uma vez e salva no banco `olympus_auth` |
| `OLYMPUS_ACCESS_TOKEN_TTL` | `PT15M` | Duração ISO-8601 |
| `OLYMPUS_REFRESH_TOKEN_TTL` | `P7D` | Duração ISO-8601 |
| `OLYMPUS_ENCRYPTION_KEY` | chave dev fixa | Base64 de 32 bytes para AES-256-GCM das senhas SMTP por tenant, dos client secrets de SSO e dos cookies do fluxo SSO (`openssl rand -base64 32`); **obrigatória** em `prod` |
| `OLYMPUS_PUBLIC_URL` | `http://localhost:3000` | Base usada nos links de redefinição de senha e nas URIs de redirecionamento do SSO (`<url>/api/auth/sso/<chave>/callback`); precisa ser a origem real do navegador ([sso.md](sso.md)) |
| `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER` | `false` | `true` aceita issuer OIDC `http://` (só desenvolvimento, **par do mock OIDC local**: ligue junto com `OLYMPUS_MOCK_OIDC_ENABLED=true`, ver [sso.md](sso.md#teste-local-com-o-mock-oidc)); em produção mantenha `false` — o `docker-compose.gcp.yml` força `false` |
| `OLYMPUS_LOGIN_MAX_ATTEMPTS` / `WINDOW` | `10` / `PT5M` | Rate limit de tentativas falhas de login, por usuário + IP do cliente. O IP real vem do `X-Forwarded-For` somente de proxies internos (`server.forward-headers-strategy: native`), então o cliente não consegue trocá-lo para burlar o limite |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, `SMTP_TLS` | vazio | SMTP global; se vazio, e-mails de reset são gravados no log do `auth-service` |

---

## `registry-service`

| Variável | Padrão dev | Observações |
| --- | --- | --- |
| `OLYMPUS_HEALTH_INTERVAL` | `PT30S` | Intervalo de verificação periódica dos módulos cadastrados |
| `OLYMPUS_MANIFEST_TIMEOUT` | `PT5S` | Timeout ao buscar `/.well-known/module-manifest` |

---

## `core-service`

| Variável | Padrão dev | Observações |
| --- | --- | --- |
| `OLYMPUS_FILES_DIR` | `/data/files` (no container) | Volume persistente de arquivos enviados |
| `OLYMPUS_MAX_UPLOAD` | `10MB` | Limite de upload (Nginx/Ingress limitam a `12m`) |
| `OLYMPUS_BACKUPS_DIR` | `./data/backups` (`/data/backups` no container) | Volume de backups/uploads de restauração; **não** pode ficar dentro de `OLYMPUS_FILES_DIR` ([backup-restore.md](backup-restore.md)) |
| `OLYMPUS_AUTH_URL` / `OLYMPUS_REGISTRY_URL` / `OLYMPUS_GATEWAY_URL` | `http://localhost:8081` / `:8082` / `:8080` | Endereços internos usados pela orquestração do backup (no Compose/k8s: `auth-service`, `registry-service`, `gateway`) |
| `OLYMPUS_BACKUP_MAX_UPLOAD` | `2GB` | Tamanho máximo do arquivo de backup enviado (nginx `location /api/core/backups` e Ingress `olympus-backups` usam `2048m`) |
| `OLYMPUS_BACKUP_MAX_EXTRACTED` | `20GB` | Limite do conteúdo descompactado no restore (proteção contra zip bomb) |
| `OLYMPUS_BACKUP_RETENTION_COUNT` / `OLYMPUS_BACKUP_RETENTION_DAYS` | `10` / `30` | Retenção local dos backups |
| `OLYMPUS_BACKUP_MIN_PASSWORD` | `12` | Tamanho mínimo da senha de criptografia do backup |

---

## `gateway`

| Variável | Padrão dev | Observações |
| --- | --- | --- |
| `OLYMPUS_GATEWAY_PORT` | `8088` | Porta publicada no host (`8080` fica livre para outros apps locais) |
| `OLYMPUS_AUTH_URL` | `http://auth-service:8081` | |
| `OLYMPUS_REGISTRY_URL` | `http://registry-service:8082` | |
| `OLYMPUS_CORE_URL` | `http://core-service:8083` | |
| `OLYMPUS_ROUTES_REFRESH` | `PT10S` | Polling de rotas dinâmicas de módulos no `registry-service` |
| `OLYMPUS_CORS_ORIGINS` | `http://localhost:3000,http://localhost:5173` | Origens permitidas no CORS |
| `OLYMPUS_HSTS_ENABLED` | `false` (`true` em `prod`) | Ativa header `Strict-Transport-Security` |
| `OLYMPUS_GATEWAY_RESPONSE_TIMEOUT` | `120s` | Tempo máximo sem receber bytes de uma resposta dos serviços (não limita downloads/uploads de backup em streaming) |

---

## `frontend` (nginx)

| Variável | Padrão | Observações |
| --- | --- | --- |
| `OLYMPUS_HTTP_PORT` | `3000` | Porta publicada no host |
| `GATEWAY_URL` | `http://gateway:8080` | Destino do `proxy_pass` para `/api/` |

---

## Módulos (`olympus-module-sdk` e `.env` do módulo)

| Variável / Propriedade | Padrão | Observações |
| --- | --- | --- |
| `OLYMPUS_MODULE_BASE_URL` (`olympus.module.public-base-url`) | `http://<key>-module:<port>` | URL impressa no log de startup para registro no Olympus |
| `OLYMPUS_JWKS_URI` (`olympus.module.jwks-uri`) | `http://auth-service:8081/.well-known/jwks.json` | |
| `OLYMPUS_PLATFORM_URL` (`olympus.module.platform-url`) | `http://auth-service:8081` | Usada pelo `PlatformClient` |
| `OLYMPUS_SDK_VERSION` | `latest` | Versão do `olympus-module-sdk` no Docker build (ou SemVer fixa `1.1.0`) |
| `GITHUB_ACTOR` / `GITHUB_TOKEN` / `MAVEN_SETTINGS_FILE` | — | Credenciais GitHub Packages (`read:packages`) passadas via **BuildKit secret** (nunca `ARG`/`ENV`) |

---

## SonarQube (`quality/sonarqube/.env`)

| Variável | Padrão | Observações |
| --- | --- | --- |
| `SONAR_BIND_ADDRESS` | `127.0.0.1` | Mantém SonarQube acessível apenas localmente |
| `SONAR_HOST_PORT` | `9000` *(módulos usam `9010`)* | **Altere se a porta estiver ocupada** (ex.: `9001`). Lida por `docker-compose.yml`, `bootstrap.sh` e `analyze.sh` |
| `SONAR_ADMIN_PASSWORD` | — | Obrigatória antes de rodar `bootstrap.sh` |
| `SONAR_DB_NAME` / `SONAR_DB_USER` / `SONAR_DB_PASSWORD` | `sonar` / `sonar` / dev default | Banco exclusivo do SonarQube |
| `SONAR_COVERAGE_MIN` | `90` | Mínimo configurado no Quality Gate `Olympus` |
