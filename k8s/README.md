# Olympus on Kubernetes

Kustomize manifests for the Olympus platform. Service names, ports, probes and env vars follow
[`docs/configuration.md`](../docs/configuration.md).

```
k8s/
  base/                      Deployments, Services, ConfigMap olympus-config, Ingress, HPAs, PDBs, NetworkPolicies
  components/postgres/       in-cluster Postgres 17 (StatefulSet + headless Service + 5Gi PVC + init script) — dev only
  overlays/dev/              namespace olympus-dev, in-cluster Postgres, 1 replica, no HPA, host olympus.local
  overlays/prod/             namespace olympus, external managed Postgres, SPRING_PROFILES_ACTIVE=prod,
                             2+ replicas, HPA, PDB minAvailable 1, TLS
```

Module manifests are not part of the platform: every module generated from `templates/module`
(`./scripts/new-module.sh`) carries its own `k8s/` (Deployment + Service + own Postgres + NetworkPolicy).

```mermaid
flowchart LR
  U[Browser] --> I[Ingress nginx]
  I -- "/api/**" --> G[gateway:8080]
  I -- "/" --> F[frontend:80]
  G --> A[auth-service:8081]
  G --> R[registry-service:8082]
  G --> C[core-service:8083]
  G -. "/api/modules/{prefix}/**" .-> M[modules e.g. example-module:8090]
  A & R & C --> P[(Postgres)]
```

Routing: the Ingress sends `/api/**` straight to the gateway (no path rewrite — the gateway routes on
the `/api/...` prefixes) and everything else to the frontend. The frontend's nginx can also proxy
`/api/` to `GATEWAY_URL=http://gateway:8080` (that is how docker-compose works), so the SPA works
either way; in Kubernetes the Ingress saves that extra hop. Uploads are capped at 12 MB by the
`nginx.ingress.kubernetes.io/proxy-body-size: 12m` annotation (`OLYMPUS_MAX_UPLOAD` is 10 MB).

## Prerequisites

- A cluster with the [ingress-nginx](https://kubernetes.github.io/ingress-nginx/) controller in the
  `ingress-nginx` namespace (otherwise adjust `base/networkpolicy.yaml`).
- metrics-server (HPAs, prod).
- cert-manager with a `ClusterIssuer` named `letsencrypt-prod` (prod TLS; change the annotation otherwise).
- `kubectl` ≥ 1.27 (built-in Kustomize v5).

## 1. Build and push images

Each service has its own image `olympus/<name>`: `auth-service`, `registry-service`, `core-service`,
`gateway`, `frontend` (modules build their own image from their own repository).

```bash
TAG=1.0.0
REG=registry.example.com/olympus
for svc in auth-service registry-service core-service gateway frontend; do
  docker build -t olympus/$svc:latest -t $REG/$svc:$TAG <path-to-$svc-build-context>
  docker push $REG/$svc:$TAG        # prod only
done
```

- **Dev on kind/minikube**: no push needed — `kind load docker-image olympus/<svc>:latest`
  (or `minikube image load …`). The base uses `imagePullPolicy: IfNotPresent`.
- **Prod**: edit `images:` in `overlays/prod/kustomization.yaml`, or in CI:
  `cd k8s/overlays/prod && kustomize edit set image olympus/gateway=$REG/gateway:$TAG`.

JVM containers run as UID/GID 1000 with a read-only root filesystem (`/tmp` is an emptyDir), so
images must not need to write outside `/tmp` (and `/data/files` for core-service).

## 2. Create secrets

Both overlays build the Secret `olympus-secrets` with a `secretGenerator` from a git-ignored
`secrets.env` (one `KEY=value` per line). Start from the committed example:

```bash
cp k8s/overlays/dev/secrets.env.example k8s/overlays/dev/secrets.env
$EDITOR k8s/overlays/dev/secrets.env
```

| Key | Used by | Notes |
|---|---|---|
| `DB_USERNAME`, `DB_PASSWORD` | auth, registry, core (+ Postgres in dev) | |
| `POSTGRES_PASSWORD` | in-cluster Postgres (dev) | must equal `DB_PASSWORD` |
| `OLYMPUS_INTERNAL_KEY` | auth, registry, core, gateway | `X-Internal-Key` |
| `OLYMPUS_ROOT_PASSWORD` | auth | initial `rootuser` password |
| `OLYMPUS_ENCRYPTION_KEY` | auth | `openssl rand -base64 32` |
| `OLYMPUS_JWT_PRIVATE_KEY` | auth | optional in dev; **required** in prod (from `jwt-private-key.pem`) |
| `SMTP_PASSWORD` | auth | optional |

Generator names get a content hash (`olympus-secrets-<hash>`), so changing a secret rolls the pods.
Never commit `secrets.env` or `*.pem` (both are in `.gitignore`). In real prod pipelines prefer
generating these files from a secret manager (or replace the generator with External Secrets /
Sealed Secrets producing a Secret with the same keys).

## 3. Deploy

```bash
# dev (in-cluster Postgres, http://olympus.local)
kubectl apply -k k8s/overlays/dev
kubectl -n olympus-dev get pods -w
echo "$(minikube ip 2>/dev/null || echo 127.0.0.1) olympus.local" | sudo tee -a /etc/hosts
```

Render without applying: `kubectl kustomize k8s/overlays/dev`.

```bash
# prod
cd k8s/overlays/prod
cp secrets.env.example secrets.env && $EDITOR secrets.env
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private-key.pem
# replace <managed-host> in db-urls.yaml and olympus.example.com in kustomization.yaml
kubectl apply -k .
```

Prod expects the managed Postgres to already have the databases `olympus_auth`, `olympus_registry`
and `olympus_core`, owned by `DB_USERNAME` (the dev init script `components/postgres/init-databases.sh`
shows the equivalent SQL). `DB_URL` per service is set in `overlays/prod/db-urls.yaml`
(`jdbc:postgresql://<managed-host>:5432/olympus_<svc>?sslmode=require`).

## 4. Add a module

1. Deploy the module in the same namespace, labelled `app.kubernetes.io/part-of: olympus` and
   `app.kubernetes.io/component: module` (required by the NetworkPolicies), with
   `OLYMPUS_JWKS_URI=http://auth-service:8081/.well-known/jwks.json`.
2. Deploy the module's **own database** next to it (never the platform Postgres) with a NetworkPolicy that admits
   only the module's pods — `templates/module/k8s/db.yaml` is the template.
3. Register it in the admin UI with base URL `http://<service>:<port>` (the module logs it at startup:
   `Register in Olympus with base URL: ...`).

A module generated with `./scripts/new-module.sh ~/code/olympus-billing billing 8091` has these manifests in its
own `k8s/` ([template README](../templates/module/k8s/README.md)). From that module's repository:

```bash
docker build --build-context olympus-sdk=<olympus>/platform/olympus-module-sdk -t olympus/billing-module .
kubectl apply -k k8s -n olympus-dev
# admin UI → Modules → base URL from the module log, e.g. http://billing-module:8091
```

## Key management

- `OLYMPUS_JWT_PRIVATE_KEY` is a PKCS#8 PEM RSA key used to sign access tokens (RS256); the public
  half is published at `/.well-known/jwks.json` and verified by gateway, services and modules.
- If unset, auth-service generates a key once and stores it in its database — fine for dev with one
  replica, but in prod always inject it so every replica (and every fresh database) uses the same key.
- A multi-line PEM cannot be expressed in an env file, so prod adds it via
  `secretGenerator.files: OLYMPUS_JWT_PRIVATE_KEY=jwt-private-key.pem`. Do the same in dev if you want a fixed key.
- Rotating the key invalidates all issued access tokens (users log in again; refresh tokens live in the DB).
- `OLYMPUS_ENCRYPTION_KEY` encrypts tenant SMTP passwords at rest; changing it makes the stored ones unreadable.

## Scaling notes

| Service | Dev | Prod | Notes |
|---|---|---|---|
| gateway, auth-service, registry-service, frontend | 1 | 2 (HPA 2–5, CPU 70%) | stateless; PDB `minAvailable: 1` on gateway/auth in prod |
| core-service | 1 | 1 | files PVC is ReadWriteOnce + `Recreate` strategy |
| postgres | 1 (StatefulSet) | external | |

- **auth-service** replicas must share the JWT signing key → inject `OLYMPUS_JWT_PRIVATE_KEY` (prod does).
- **core-service** stores uploads in `/data/files`. To scale beyond 1 replica switch the `core-files`
  PVC to a ReadWriteMany storage class (NFS/EFS/Azure Files/CephFS), set the Deployment strategy back to
  `RollingUpdate`, and add an HPA — or move files to object storage.
- JVM sizing: `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75` derives the heap from the memory limit;
  startup probes allow up to 3 minutes (`5s × 36`) before liveness kicks in.

## Security defaults

- Pods: `seccompProfile: RuntimeDefault`, `allowPrivilegeEscalation: false`, capabilities dropped,
  no service-account token. JVMs and Postgres run as non-root; JVMs use a read-only root filesystem.
- The stock nginx frontend image starts as root (binds :80, renders its config template), so it keeps
  only `CHOWN/SETUID/SETGID/NET_BIND_SERVICE` and a writable root FS; switch to `nginx-unprivileged`
  to harden further (see the comment in `base/frontend.yaml`).
- NetworkPolicies: default-deny ingress; only gateway/frontend are reachable from the ingress
  controller; backend services and modules accept traffic from Olympus pods; Postgres only from
  auth/registry/core. Egress is open (managed DB, SMTP, external modules).
