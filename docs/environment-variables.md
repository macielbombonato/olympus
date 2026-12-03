# Catálogo Completo de Variáveis de Ambiente (Código, Docker e GKE)

Inventário exaustivo de todas as variáveis de ambiente e chaves de configuração usadas pela plataforma Olympus, extraído diretamente dos arquivos `application*.yml`, classes `@ConfigurationProperties` (`*Properties.java`), `docker-compose.yml`, templates Nginx/Vite e manifestos Kubernetes (`k8s/` e `templates/module/`).

> Resumo rápido de portas e arquivos `.env`: [`docs/configuration.md`](configuration.md).
> Quando `SPRING_PROFILES_ACTIVE=prod` está ativo, `StartupGuard`, `ProdSecretsCheck` e `ProdSecretRules` impedem o boot se segredos obrigatórios estiverem vazios ou ainda nos valores padrão de desenvolvimento.

---

## Como gerar os segredos reais para GKE (sem nunca versionar no Git)

Antes de aplicar `k8s/overlays/prod` ou `k8s/overlays/cloudsql`, gere valores únicos fora do Git:

```bash
# 1. Chave interna entre gateway/serviços (X-Internal-Key)
openssl rand -hex 32

# 2. Chave AES-256-GCM para senhas SMTP por tenant (OBRIGATÓRIO guardar fora do cluster!)
openssl rand -base64 32

# 3. Senha inicial do usuário rootuser e senha do PostgreSQL
openssl rand -base64 24

# 4. Par de chaves JWT RS256 em formato PKCS#8 PEM (obrigatório em prod com >= 2 réplicas)
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private-key.pem
```

> **Atenção:** o leitor PEM do `auth-service` (`PemKeys.java`) exige chave **PKCS#8** (`-----BEGIN PRIVATE KEY-----`), gerada por `openssl genpkey`. Não use `openssl genrsa` sem converter, pois o formato PKCS#1 (`-----BEGIN RSA PRIVATE KEY-----`) falha ao carregar.

### Criando o Secret manualmente via `kubectl` (alternativa ao `secretGenerator`)

Os overlays `k8s/overlays/prod` e `k8s/overlays/cloudsql` já criam o Secret `olympus-secrets` com hash automático via `secretGenerator` a partir dos arquivos gitignored `secrets.env` (veja [`k8s/overlays/prod/secrets.env.example`](../k8s/overlays/prod/secrets.env.example)) e `jwt-private-key.pem`. Caso queira gerar o Secret diretamente no cluster fora do Kustomize (lembrando de remover/substituir `secretGenerator` se não quiser sufixo de hash):

```bash
kubectl -n olympus create secret generic olympus-secrets \
  --from-env-file=k8s/overlays/prod/secrets.env \
  --from-file=OLYMPUS_JWT_PRIVATE_KEY=k8s/overlays/prod/jwt-private-key.pem
```

---

## Heroku (resumo)

No Heroku as mesmas variáveis viram **Config Vars** de cada app (tabelas por app em
[`deploy-heroku.md` §8.6](deploy-heroku.md#86-config-vars-por-app)). Diferenças em relação ao GKE:

| Variável | Comportamento no Heroku |
| --- | --- |
| `PORT` | Injetada pelo Heroku; os serviços usam `server.port: ${PORT:<padrão>}` e o nginx `listen ${PORT}`. Não defina `SERVER_PORT` (ele tem precedência) |
| `DATABASE_URL` | Criada pelo add-on Heroku Postgres; o `olympus-common` (`DatabaseUrlEnvironmentPostProcessor`) a converte no boot em `DB_URL` (`jdbc:...?sslmode=require`), `DB_USERNAME` e `DB_PASSWORD` quando `DB_URL` não está definido |
| `GATEWAY_HOST_HEADER` (frontend) | Host enviado ao gateway; padrão `$host`. No Heroku = host do app gateway (o roteador escolhe o app pelo `Host`) |
| `OLYMPUS_*_URL`, `OLYMPUS_JWKS_URI` | URLs HTTPS públicas reais de cada app (`https://<app>-xxxxxxxxxxxx.herokuapp.com`) |
| `OLYMPUS_FILES_DIR` / `OLYMPUS_BACKUPS_DIR` | `/tmp/olympus/files` e `/tmp/olympus/backups` (disco efêmero) |
| `JAVA_TOOL_OPTIONS` / `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` / `SERVER_TOMCAT_THREADS_MAX` | `-Xmx` explícito por tamanho de dyno, pool `5` (Essential: 20 conexões), `50` threads |

---

## 1. Variáveis compartilhadas pelos serviços Java (`auth`, `registry`, `core`, `gateway`)

| Variável | Serviços | Obrigatória? | Onde é usada | Tipo no K8s | Padrão dev | Valor sugerido para GKE (placeholders) |
| --- | --- | --- | --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Todos os Java | **Sim (prod)** | `application-prod.yml`, `StartupGuard`, `ProdSecretsCheck` | ConfigMap (`olympus-config`) | *(vazio)* | `prod` |
| `JAVA_TOOL_OPTIONS` | Todos os Java | Recomendada | `service.Dockerfile`, `k8s/base/*.yaml` | Env direto no Deployment | `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError` | `-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError` |
| `DB_URL` | `auth`, `registry`, `core` | **Sim** | `application*.yml` (`spring.datasource.url`) | Env direto no Deployment (`db-urls.yaml` / `cloudsql-proxy.yaml`) | `jdbc:postgresql://postgres:5432/olympus_<svc>` | **Cloud SQL Proxy:** `jdbc:postgresql://127.0.0.1:5432/olympus_<svc>`<br/>**Cloud SQL IP privado:** `jdbc:postgresql://<PRIVATE_IP>:5432/olympus_<svc>?sslmode=require` |
| `DB_USERNAME` | `auth`, `registry`, `core` | **Sim** | `application*.yml` (`spring.datasource.username`) | Secret (`olympus-secrets`) | `olympus` | `olympus` *(ou usuário criado no Cloud SQL)* |
| `DB_PASSWORD` | `auth`, `registry`, `core` | **Sim** | `application*.yml`, `SecretPolicy`, `ProdSecretRules` | Secret (`olympus-secrets`) | `olympus` *(recusada em `prod`)* | `change-me-db-password` *(gerar com `openssl rand -base64 24`)* |
| `OLYMPUS_INTERNAL_KEY` | `auth`, `registry`, `core`, `gateway` | **Sim** | `OlympusProperties`, `InternalKeyFilter`, `ProdSecretsCheck` | Secret (`olympus-secrets`) | `dev-internal-key-change-me` *(recusada em `prod`)* | `change-me-internal-key` *(gerar com `openssl rand -hex 32`)* |
| `OLYMPUS_JWKS_URI` | `registry`, `core`, `gateway` | **Sim** | `OlympusProperties`, `OlympusGatewayProperties` | ConfigMap (`olympus-config`) | `http://localhost:8081/.well-known/jwks.json` | `http://auth-service:8081/.well-known/jwks.json` |
| `OLYMPUS_ISSUER` | Todos os Java | **Sim** | `OlympusProperties`, `OlympusGatewayProperties` | ConfigMap (`olympus-config`) | `olympus` | `olympus` |
| `OLYMPUS_CORE_URL` | `auth`, `registry`, `gateway` | **Sim** | `OlympusProperties`, `HttpAuditPublisher` | ConfigMap (`olympus-config`) | `http://localhost:8083` | `http://core-service:8083` |
| `OLYMPUS_AUDIT_ENABLED` *(relaxed binding)* | `auth`, `registry`, `core` | Opcional | `OlympusProperties.auditEnabled` | ConfigMap (opcional) | `true` | `true` |

---

## 2. `auth-service` (Porta `8081`)

| Variável | Obrigatória? | Onde é usada | Tipo no K8s | Padrão dev | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `SERVER_PORT` | Opcional | `server.port` (relaxed binding; tem precedência sobre `PORT`) | Env (opcional) | `8081` | `8081` |
| `OLYMPUS_ROOT_PASSWORD` | **Sim (prod)** | `AuthProperties`, `RootSeeder`, `StartupGuard` | Secret (`olympus-secrets`) | `Olympus#Dev2026` *(fallback apenas fora de `prod`)* | `change-me-strong-password` *(altere após o 1º login em Meu Perfil)* |
| `OLYMPUS_ROOT_EMAIL` | Opcional | `AuthProperties`, `RootSeeder` | ConfigMap (opcional) | `root@olympus.local` | `admin@sua-empresa.com` |
| `OLYMPUS_DEFAULT_TENANT` | Opcional | `AuthProperties`, `RootSeeder` | ConfigMap (`olympus-config`) | `default` | `default` |
| `OLYMPUS_JWT_PRIVATE_KEY` | **Sim (prod >= 2 réplicas)** | `AuthProperties`, `SigningKeyProvider`, `PemKeys` | Secret (`olympus-secrets` via `jwt-private-key.pem`) | *(vazio — gera e persiste no banco)* | Conteúdo PEM PKCS#8 gerado via `openssl genpkey` |
| `OLYMPUS_ENCRYPTION_KEY` | **Sim (prod)** | `AuthProperties`, `CryptoService`, `SecretPolicy` (senhas SMTP, client secrets e cookies do SSO) | Secret (`olympus-secrets`) | Chave dev fixa *(recusada em `prod`)* | Base64 de 32 bytes (`openssl rand -base64 32`) — **guardar fora do cluster!** |
| `OLYMPUS_PUBLIC_URL` | **Sim (prod)** | `AuthProperties`, links de reset de senha, URIs de redirecionamento do SSO (`SsoUrls`) | ConfigMap (`olympus-config`) | `http://localhost:3000` | `https://olympus.sua-empresa.com` *(sem barra final; HTTPS fixo para SSO)* |
| `OLYMPUS_SSO_ALLOW_INSECURE_ISSUER` | Opcional | `SsoProperties` (aceita issuer OIDC `http://`) | — *(não definir em produção; o `docker-compose.gcp.yml` força `false`)* | `false` | `false` |
| `OLYMPUS_ACCESS_TOKEN_TTL` | Opcional | `AuthProperties`, `JwtService` (ISO-8601) | ConfigMap (opcional) | `PT15M` | `PT15M` |
| `OLYMPUS_REFRESH_TOKEN_TTL` | Opcional | `AuthProperties`, `RefreshTokenService` | ConfigMap (opcional) | `P7D` | `P7D` |
| `OLYMPUS_LOGIN_MAX_ATTEMPTS` | Opcional | `LoginSecurityProperties` | ConfigMap (opcional) | `10` | `10` |
| `OLYMPUS_LOGIN_WINDOW` | Opcional | `LoginSecurityProperties` (ISO-8601) | ConfigMap (opcional) | `PT5M` | `PT5M` |
| `OLYMPUS_LOGIN_MAX_KEYS` | Opcional | `LoginSecurityProperties` (bucket cache) | ConfigMap (opcional) | `10000` | `10000` |
| `SMTP_HOST` | Opcional | `AuthProperties.Smtp`, `MailService` | ConfigMap (se usar SMTP global) | *(vazio — loga tokens no console)* | `smtp.sendgrid.net` *(ou deixe vazio se configurar SMTP por tenant na UI)* |
| `SMTP_PORT` | Opcional | `AuthProperties.Smtp` | ConfigMap | `587` | `587` |
| `SMTP_USERNAME` | Opcional | `AuthProperties.Smtp` | ConfigMap / Secret | *(vazio)* | Usuário SMTP *(ex.: `apikey`)* |
| `SMTP_PASSWORD` | Opcional | `AuthProperties.Smtp` | Secret (`olympus-secrets`, `optional: true`) | *(vazio)* | `change-me-smtp-password` |
| `SMTP_FROM` | Opcional | `AuthProperties.Smtp` | ConfigMap | `noreply@olympus.local` | `noreply@sua-empresa.com` |
| `SMTP_TLS` | Opcional | `AuthProperties.Smtp` | ConfigMap | `true` | `true` |

> **Somente desenvolvimento local (Docker Compose, não existem no K8s/GKE/Heroku):** `OLYMPUS_ENV` (`local` no
> `.env.example`; `production` no `.env.gcp.example`), `OLYMPUS_MOCK_OIDC_ENABLED` (`false`), `OLYMPUS_MOCK_OIDC_PORT`
> (`9099`), `OLYMPUS_MOCK_OIDC_SESSION_PROVIDER`, `OLYMPUS_MOCK_OIDC_EMAIL`, `OLYMPUS_MOCK_OIDC_EMAIL_DOMAIN`, `OLYMPUS_MOCK_OIDC_OKTA_URL`,
> `OLYMPUS_MOCK_OIDC_GOOGLE_HD`, `OLYMPUS_MOCK_OIDC_SESSION_FALLBACK`, `OLYMPUS_MOCK_OIDC_EMAIL_VERIFIED` e
> `COMPOSE_PROFILES=mock-oidc` controlam o mock OIDC do
> `docker-compose.yml` e **não** são lidas pelos serviços Java. Detalhes e travas em
> [`sso.md`](sso.md#teste-local-com-o-mock-oidc). Nenhuma delas deve ser criada em ConfigMap/Secret/Config Vars.

---

## 3. `registry-service` (Porta `8082`)

| Variável | Obrigatória? | Onde é usada | Tipo no K8s | Padrão dev | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `OLYMPUS_HEALTH_INTERVAL` | Opcional | `RegistryProperties` (`olympus.registry.health-interval`) | ConfigMap (`olympus-config`) | `PT30S` | `PT30S` |
| `OLYMPUS_MANIFEST_TIMEOUT` | Opcional | `RegistryProperties` (`olympus.registry.manifest-timeout`) | ConfigMap (opcional) | `PT5S` | `PT5S` |

*(Além das variáveis compartilhadas `DB_*`, `OLYMPUS_INTERNAL_KEY`, `OLYMPUS_JWKS_URI`, `OLYMPUS_ISSUER`, `OLYMPUS_CORE_URL`, `SPRING_PROFILES_ACTIVE` e `JAVA_TOOL_OPTIONS`.)*

---

## 4. `core-service` (Porta `8083`)

| Variável | Obrigatória? | Onde é usada | Tipo no K8s | Padrão dev | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `OLYMPUS_FILES_DIR` | **Sim (container)** | `CoreProperties`, `FileService` | ConfigMap (`olympus-config`) | `./data/files` | `/data/files` *(montado no PVC `core-files`)* |
| `OLYMPUS_MAX_UPLOAD` | Opcional | `spring.servlet.multipart.max-file-size` / `max-request-size` | ConfigMap (opcional) | `10MB` | `10MB` *(manter ≤ `12m` do Ingress/nginx)* |
| `OLYMPUS_BACKUPS_DIR` | **Sim (container)** | `BackupProperties`, `BackupStorage` | ConfigMap (`olympus-config`) | `./data/backups` | `/data/backups` *(montado no PVC `core-backups`, **separado** de `/data/files`)* |
| `OLYMPUS_AUTH_URL` | **Sim (backup)** | `BackupProperties`, `PlatformClient` | ConfigMap (`olympus-config`) | `http://localhost:8081` | `http://auth-service:8081` |
| `OLYMPUS_REGISTRY_URL` | **Sim (backup)** | `BackupProperties`, `PlatformClient` | ConfigMap (`olympus-config`) | `http://localhost:8082` | `http://registry-service:8082` |
| `OLYMPUS_GATEWAY_URL` | **Sim (backup)** | `BackupProperties` (força refresh de rotas após restore) | ConfigMap (`olympus-config`) | `http://localhost:8080` | `http://gateway:8080` |
| `OLYMPUS_BACKUP_MAX_UPLOAD` | Opcional | `BackupProperties.maxUploadSize` | ConfigMap (`olympus-config`) | `2GB` | `2GB` *(alinhado ao Ingress `olympus-backups` `2048m`)* |
| `OLYMPUS_BACKUP_MAX_EXTRACTED` | Opcional | `BackupProperties.maxExtractedSize` (guard zip-bomb) | ConfigMap (opcional) | `20GB` | `20GB` |
| `OLYMPUS_BACKUP_RETENTION_COUNT` | Opcional | `BackupProperties.retentionCount` | ConfigMap (`olympus-config`) | `10` | `10` |
| `OLYMPUS_BACKUP_RETENTION_DAYS` | Opcional | `BackupProperties.retentionDays` | ConfigMap (`olympus-config`) | `30` | `30` |
| `OLYMPUS_BACKUP_MIN_PASSWORD` | Opcional | `BackupProperties.minPasswordLength` | ConfigMap (opcional) | `12` | `12` |
| `OLYMPUS_BACKUP_MAX_ENTRIES` *(relaxed binding)* | Opcional | `BackupProperties.maxEntries` | ConfigMap (opcional) | `1000000` | `1000000` |
| `OLYMPUS_BACKUP_MAX_MODULE_SIZE` *(relaxed binding)* | Opcional | `BackupProperties.maxModuleSize` | ConfigMap (opcional) | `5GB` | `5GB` |
| `OLYMPUS_BACKUP_PBKDF2_ITERATIONS` *(relaxed binding)* | Opcional | `BackupProperties.pbkdf2Iterations` | ConfigMap (opcional) | `600000` | `600000` |
| `OLYMPUS_BACKUP_JOBS_PER_HOUR` *(relaxed binding)* | Opcional | `BackupProperties.jobsPerHour` | ConfigMap (opcional) | `30` | `30` |
| `OLYMPUS_BACKUP_CONNECT_TIMEOUT` / `_SERVICE_TIMEOUT` / `_MODULE_TIMEOUT` / `_UPLOAD_TTL` / `_TICKET_TTL` | Opcional | `BackupProperties` (durations ISO-8601) | ConfigMap (opcional) | `PT10S` / `PT30M` / `PT10M` / `PT24H` / `PT2M` | Padrões recomendados |

---

## 5. `gateway` (Porta `8080` no cluster; `8088` no host Docker local)

| Variável | Obrigatória? | Onde é usada | Tipo no K8s | Padrão dev | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `OLYMPUS_AUTH_URL` | **Sim** | `OlympusGatewayProperties` | ConfigMap (`olympus-config`) | `http://localhost:8081` | `http://auth-service:8081` |
| `OLYMPUS_REGISTRY_URL` | **Sim** | `OlympusGatewayProperties`, `RegistryRoutesPoller` | ConfigMap (`olympus-config`) | `http://localhost:8082` | `http://registry-service:8082` |
| `OLYMPUS_CORE_URL` | **Sim** | `OlympusGatewayProperties` | ConfigMap (`olympus-config`) | `http://localhost:8083` | `http://core-service:8083` |
| `OLYMPUS_ROUTES_REFRESH` | Opcional | `OlympusGatewayProperties.routesRefresh` | ConfigMap (`olympus-config`) | `PT10S` | `PT10S` |
| `OLYMPUS_CORS_ORIGINS` | **Sim (prod)** | `application.yml` (`globalcors`) | ConfigMap (`olympus-config`) | `http://localhost:3000,http://localhost:5173` | `https://olympus.sua-empresa.com` |
| `OLYMPUS_HSTS_ENABLED` | Opcional | `OlympusSecurityProperties`, `SecurityHeadersWebFilter` | ConfigMap (`application-prod.yml` fixa `true`) | `false` (`true` em `prod`) | `true` *(automático com `SPRING_PROFILES_ACTIVE=prod`)* |
| `OLYMPUS_GATEWAY_RESPONSE_TIMEOUT` | Opcional | `application.yml` (`httpclient.response-timeout`) | ConfigMap (opcional) | `120s` | `120s` |
| `OLYMPUS_GATEWAY_PORT` | Apenas Docker Compose | `docker-compose.yml` | Não usada em K8s | `8088` | *(Service K8s usa porta `8080`)* |

---

## 6. `frontend` (Nginx `8080` interno / Service `80`)

| Variável | Obrigatória? | Onde é usada | Tipo no K8s | Padrão | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `GATEWAY_URL` | **Sim** | `frontend/Dockerfile`, `default.conf.template` (`proxy_pass`) | Env direto em `k8s/base/frontend.yaml` | `http://gateway:8080` | `http://gateway:8080` |
| `GATEWAY_HOST_HEADER` | Opcional (Heroku: sim) | `frontend/Dockerfile`, `default.conf.template` (`proxy_set_header Host`) | Não usada em K8s | `$host` | *(manter o padrão)* |
| `PORT` | Opcional | `frontend/Dockerfile` (`listen`), `15-olympus-listen.envsh` | Não usada em K8s | `8080` | *(manter o padrão)* |
| `OLYMPUS_HTTP_PORT` | Apenas Docker Compose | `docker-compose.yml` | Não usada em K8s | `3000` | *(Exposto via Ingress/Gateway TLS)* |
| `VITE_API_PROXY` | Apenas Vite dev (`npm run dev`) | `frontend/vite.config.ts` | Não usada em K8s | `http://localhost:8080` | *(Apenas dev local com `http://localhost:8088`)* |

---

## 7. Banco de dados Postgres (`components/postgres` / Overlay `cloudsql`)

| Variável | Obrigatória? | Onde é usada | Tipo no K8s | Padrão dev | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `POSTGRES_USER` | Sim (in-cluster) | `k8s/components/postgres/postgres.yaml`, `init-databases.sh` | `secretKeyRef: DB_USERNAME` | `olympus` | `olympus` |
| `POSTGRES_PASSWORD` | Sim (in-cluster) | `k8s/components/postgres/postgres.yaml` | Secret (`olympus-secrets` em `dev`) | `olympus` | Igual a `DB_PASSWORD` (apenas se usar Postgres in-cluster) |
| `POSTGRES_DB` | Apenas Docker Compose | `docker-compose.yml` | Não usada em K8s | `postgres` | *(No K8s in-cluster, `init-databases.sh` cria `olympus_*`)* |
| `PGDATA` | **Sim (in-cluster)** | `postgres.yaml`, `templates/module/k8s/db.yaml` | Env direto no StatefulSet | `/var/lib/postgresql/data/pgdata` | `/var/lib/postgresql/data/pgdata` *(obrigatório por causa de `lost+found` do GCE PD)* |
| `CLOUD_SQL_CONNECTION_NAME` | **Sim (overlay `cloudsql`)** | `k8s/overlays/cloudsql/cloudsql-proxy.yaml` | ConfigMap (`olympus-config`) | — | `PROJECT_ID:REGION:olympus-pg` |
| `POSTGRES_HOST_PORT` / `POSTGRES_BIND` | Apenas Docker Compose | `docker-compose.yml` | Não usada em K8s | `5434` / `127.0.0.1` | — |

---

## 8. Módulos independentes (`templates/module` e `olympus-module-sdk`)

| Variável | Obrigatória? | Onde é usada | Tipo no K8s | Padrão template | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `DB_NAME` | **Sim (StatefulSet `db.yaml`)** | `templates/module/k8s/db.yaml`, `module.yaml` | Secret (`<key>-db` via `db-secrets.env`) | `<dbname>` (ex.: `billing`) | Nome do banco exclusivo do módulo (ex.: `vm`) |
| `DB_USER` | **Sim (StatefulSet `db.yaml`)** | `templates/module/k8s/db.yaml` | Secret (`<key>-db`) | `<dbname>` | Usuário exclusivo do banco do módulo |
| `DB_URL` | **Sim** | `templates/module/src/main/resources/application.yml` | Env no Deployment do módulo | `jdbc:postgresql://<key>-db:5432/$(DB_NAME)` | `jdbc:postgresql://<key>-db:5432/$(DB_NAME)` *(ou Cloud SQL `127.0.0.1:5432/<dbname>`)* |
| `DB_USERNAME` / `DB_PASSWORD` | **Sim** | `application.yml` (`spring.datasource`) | Secret (`<key>-db`) | `<dbname>` / `dev-only-change-me` | Usuário e senha forte exclusiva do módulo (`openssl rand -base64 24`) |
| `OLYMPUS_JWKS_URI` | **Sim** | `OlympusModuleProperties.jwksUri` | Env / ConfigMap | `http://auth-service:8081/.well-known/jwks.json` | Mesmo namespace: `http://auth-service:8081/.well-known/jwks.json`<br/>Outro namespace: `http://auth-service.olympus.svc.cluster.local:8081/.well-known/jwks.json` |
| `OLYMPUS_PLATFORM_URL` | **Sim** | `OlympusModuleProperties.platformUrl`, `PlatformClient` | Env / ConfigMap | `http://auth-service:8081` | Mesmo namespace: `http://auth-service:8081`<br/>Outro namespace: `http://auth-service.olympus.svc.cluster.local:8081` |
| `OLYMPUS_ISSUER` | **Sim** | `OlympusModuleProperties.issuer` | Env / ConfigMap | `olympus` | `olympus` |
| `OLYMPUS_MODULE_AUDIENCE` *(relaxed binding: `olympus.module.audience`)* | Opcional | `OlympusModuleProperties.audience` | Env | `olympus` | `olympus` |
| `OLYMPUS_MODULE_BASE_URL` | **Sim** | `OlympusModuleProperties.publicBaseUrl`, `ModuleStartupLogger` | Env | `http://<key>-module:<port>` | `http://<key>-module:<port>` *(ou `.ns.svc.cluster.local:<port>` se outro namespace)* |
| `OLYMPUS_MODULE_PLATFORM_CACHE_TTL` / `_TIMEOUT` | Opcional | `OlympusModuleProperties` | Env | `PT30S` / `PT3S` | `PT30S` / `PT3S` |
| `OLYMPUS_SDK_VERSION` / `OLYMPUS_SDK_REPO` | Build time | `templates/module/Dockerfile` (`ARG`) | Build Arg | `latest` / `macielbombonato/olympus` | Fixar SemVer publicada (ex.: `1.0.0`) em produção |
| `GITHUB_TOKEN` / `GITHUB_ACTOR` / `MAVEN_SETTINGS_FILE` | Build time | `templates/module/Dockerfile` (BuildKit `--secret`) | **BuildKit secret** (nunca `ENV`!) | *(vazio)* | PAT com escopo `read:packages` apenas no momento do build |

---

## 9. Backup automático (`k8s/components/backup-cronjob` e alternativas)

| Variável | Componente | Obrigatória? | Tipo no K8s | Padrão | Valor sugerido para GKE |
| --- | --- | --- | --- | --- | --- |
| `OLYMPUS_BACKUP_PASSWORD` | `backup-cronjob` | **Fortemente recomendada** | Secret (`olympus-backup`) | *(vazio — sem criptografia)* | Senha forte ≥ 12 chars (`openssl rand -base64 24`) — **guardar fora do cluster!** |
| `BACKUP_INCLUDE_FILES` / `BACKUP_INCLUDE_MODULES` | `backup-cronjob` | Opcional | ConfigMap (`olympus-backup-config`) | `"true"` / `"true"` | `"true"` / `"true"` |
| `BACKUP_S3_URI` / `BACKUP_S3_ENDPOINT` | `backup-cronjob` (padrão S3) | Sim (se usar S3) | ConfigMap (`olympus-backup-config`) | `s3://change-me-bucket/olympus/prod/` | *(Se usar GCS, ignore após aplicar `alternatives/gcs`)* |
| `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` / `AWS_DEFAULT_REGION` | `backup-cronjob` (padrão S3) | Sim (se usar S3; arquivo vazio `touch s3-secrets.env` se usar GCS) | Secret (`olympus-backup-s3`) | `change-me` | Vazios quando substituir pelo destino GCS (`alternatives/gcs`) |
| `BACKUP_GCS_URI` | `alternatives/gcs` | **Sim (no GCP/GCS)** | ConfigMap (`olympus-backup-config`) | `gs://change-me-bucket/olympus/prod/` | `gs://meu-bucket-olympus-backups/prod/` |
| `gcs-key.json` *(arquivo no Secret `olympus-backup-gcs`)* | `alternatives/gcs` | Sim (no componente padrão `alternatives/gcs`) | Secret (`olympus-backup-gcs`, `defaultMode: 288` / `0440`) | `gcs-key.json.example` | Chave JSON da GCP Service Account com papel `roles/storage.objectCreator` no bucket |
| `AZURE_STORAGE_CONNECTION_STRING` / `BACKUP_AZURE_CONTAINER` | `alternatives/azure` | Apenas se usar Azure | Secret / ConfigMap | `change-me` | — |
| `RCLONE_CONFIG_DEST_*` / `BACKUP_RCLONE_DEST` | `alternatives/rclone` | Apenas se usar rclone | Secret / ConfigMap | `change-me` | — |
