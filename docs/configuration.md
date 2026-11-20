# Configuration reference

Every service is configured exclusively through environment variables (12-factor). Defaults in
`application.yml` are **development** defaults only; anything secret has no usable default in the
`prod` profile (the service refuses to start).

## Images, ports and probes

| Service            | Image                          | Container port | Liveness / readiness |
|--------------------|--------------------------------|----------------|----------------------|
| `postgres`         | `postgres:17-alpine`           | 5432           | `pg_isready` |
| `auth-service`     | `olympus/auth-service`         | 8081           | `/actuator/health/liveness`, `/actuator/health/readiness` |
| `registry-service` | `olympus/registry-service`     | 8082           | same |
| `core-service`     | `olympus/core-service`         | 8083           | same |
| `gateway`          | `olympus/gateway`              | 8080           | same |
| `frontend`         | `olympus/frontend` (nginx)     | 80             | `GET /healthz` |
| a module (own repo, from `templates/module`) | `olympus/<key>-module` | 8090 (or the `new-module.sh` port) | `/actuator/health/liveness`, `/actuator/health/readiness` |

Databases (one Postgres instance in dev, one database per service): `olympus_auth`, `olympus_registry`, `olympus_core`.

## Shared variables

| Variable | Used by | Dev default | Notes |
|---|---|---|---|
| `DB_URL` | auth, registry, core | `jdbc:postgresql://localhost:5432/olympus_<svc>` | |
| `DB_USERNAME` / `DB_PASSWORD` | auth, registry, core | `olympus` / `olympus` | **secret** |
| `OLYMPUS_INTERNAL_KEY` | all backend services | `dev-internal-key-change-me` | **secret**; service-to-service header `X-Internal-Key` |
| `OLYMPUS_JWKS_URI` | registry, core, gateway, modules | `http://localhost:8081/.well-known/jwks.json` | |
| `OLYMPUS_ISSUER` | all | `olympus` | expected `iss` claim |
| `OLYMPUS_CORE_URL` | auth, registry | `http://localhost:8083` | audit publishing |
| `SPRING_PROFILES_ACTIVE` | all | – | `prod` enforces secrets |

## auth-service

| Variable | Dev default | Notes |
|---|---|---|
| `OLYMPUS_ROOT_PASSWORD` | `Olympus#Dev2026` (dev profile only) | initial `rootuser` password; **required** in prod |
| `OLYMPUS_ROOT_EMAIL` | `root@olympus.local` | |
| `OLYMPUS_DEFAULT_TENANT` | `default` | key of the seeded tenant |
| `OLYMPUS_JWT_PRIVATE_KEY` | – | PKCS#8 PEM RSA key. If empty, a 2048-bit key is generated once and stored in the auth DB (dev convenience) |
| `OLYMPUS_ACCESS_TOKEN_TTL` | `PT15M` | ISO-8601 duration |
| `OLYMPUS_REFRESH_TOKEN_TTL` | `P7D` | |
| `OLYMPUS_ENCRYPTION_KEY` | dev key | base64 of 32 bytes; AES-GCM for tenant SMTP passwords; **required** in prod |
| `OLYMPUS_PUBLIC_URL` | `http://localhost:3000` | used in password-reset links |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, `SMTP_TLS` | empty | global SMTP; if empty, e-mails are logged instead of sent |

## registry-service

| Variable | Dev default |
|---|---|
| `OLYMPUS_HEALTH_INTERVAL` | `PT30S` |
| `OLYMPUS_MANIFEST_TIMEOUT` | `PT5S` |

## core-service

| Variable | Dev default |
|---|---|
| `OLYMPUS_FILES_DIR` | `./data/files` (container: `/data/files`, volume) |
| `OLYMPUS_MAX_UPLOAD` | `10MB` |

## gateway

| Variable | Dev default |
|---|---|
| `OLYMPUS_AUTH_URL` | `http://localhost:8081` |
| `OLYMPUS_REGISTRY_URL` | `http://localhost:8082` |
| `OLYMPUS_CORE_URL` | `http://localhost:8083` |
| `OLYMPUS_ROUTES_REFRESH` | `PT10S` (poll interval for dynamic module routes) |
| `OLYMPUS_CORS_ORIGINS` | `http://localhost:3000,http://localhost:5173` |

## frontend (nginx)

| Variable | Default |
|---|---|
| `GATEWAY_URL` | `http://gateway:8080` (nginx `proxy_pass` target for `/api/`) |
