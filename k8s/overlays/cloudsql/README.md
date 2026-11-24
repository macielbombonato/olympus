# Overlay `cloudsql` (GKE + Cloud SQL Auth Proxy + Workload Identity)

Overlay opcional para executar o Olympus em produção no **Google Kubernetes Engine (GKE)** conectando `auth-service`, `registry-service` e `core-service` ao **Cloud SQL for PostgreSQL** por meio do sidecar nativo **Cloud SQL Auth Proxy v2** (`initContainers` com `restartPolicy: Always`, suportado em GKE ≥ 1.29) e **Workload Identity**.

> Se você optar por **Cloud SQL via IP privado direto** (sem sidecar proxy), o overlay padrão [`../prod`](../prod/kustomization.yaml) já atende — basta preencher o IP privado em `db-urls.yaml`.

## O que este overlay altera sobre `k8s/base`

1. Cria o `ServiceAccount/olympus-cloudsql` anotado com `iam.gke.io/gcp-service-account`.
2. Injeta o sidecar `cloud-sql-proxy:2.14.3` em `auth-service`, `registry-service` e `core-service`, conectando em `127.0.0.1:5432` via IAM/mTLS para `CLOUD_SQL_CONNECTION_NAME` (`PROJECT_ID:REGION:INSTANCE`).
3. Configura `SPRING_PROFILES_ACTIVE=prod`, dimensionamento de produção, HPA (`minReplicas: 2`), PDB (`minAvailable: 1`) e TLS nos Ingress `olympus` e `olympus-backups`.

## Antes de aplicar

1. Ajuste `serviceaccount.yaml` (`iam.gke.io/gcp-service-account`).
2. Ajuste `kustomization.yaml`: `CLOUD_SQL_CONNECTION_NAME`, imagens no Artifact Registry e domínio em `OLYMPUS_PUBLIC_URL`, `OLYMPUS_CORS_ORIGINS` e `Ingress`.
3. Se a instância Cloud SQL possuir **somente IP privado**, descomente `- "--private-ip"` em `cloudsql-proxy.yaml`.
4. Crie os arquivos locais (gitignored):
   ```bash
   cp k8s/overlays/cloudsql/secrets.env.example k8s/overlays/cloudsql/secrets.env
   openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out k8s/overlays/cloudsql/jwt-private-key.pem
   # Edite k8s/overlays/cloudsql/secrets.env com valores reais
   ```
5. Valide e aplique:
   ```bash
   kubectl kustomize k8s/overlays/cloudsql | less
   kubectl apply -k k8s/overlays/cloudsql
   ```

Guia completo (console do Google Cloud passo a passo, VPC, custos e recriação do cluster aos 90 dias): [`docs/database-gcp.md`](../../docs/database-gcp.md) e [`docs/deploy-gke.md`](../../docs/deploy-gke.md).
