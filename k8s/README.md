# Olympus no Kubernetes (`k8s/`)

Manifestos Kustomize da plataforma Olympus. Nomes de serviços, portas, probes e variáveis seguem [`docs/configuration.md`](../docs/configuration.md).

```text
k8s/
├── base/                    Deployments, Services, ConfigMap olympus-config, Ingress, HPAs, PDBs, NetworkPolicies
├── components/postgres/     Postgres 17 em cluster (StatefulSet + headless Service + PVC 5Gi + init) — apenas dev
├── components/backup-cronjob/ CronJob de backup diário + envio externo (S3/GCS/Azure/rclone) — opcional
├── examples/                pg_dump de módulos SEM contrato de backup (exemplo)
├── overlays/dev/            namespace olympus-dev, Postgres em cluster, 1 réplica, host olympus.local
├── overlays/prod/           namespace olympus, Postgres gerenciado externo (IP/host), SPRING_PROFILES_ACTIVE=prod,
│                            2+ réplicas, HPA, PDB minAvailable 1, TLS
└── overlays/cloudsql/       namespace olympus, Cloud SQL Auth Proxy v2 (sidecar + Workload Identity),
                             mesmo perfil de produção de overlays/prod
```

> **Deploy no Google Cloud (GKE)?** Consulte [`docs/gke-readiness-report.md`](../docs/gke-readiness-report.md), [`docs/deploy-gke.md`](../docs/deploy-gke.md), [`docs/database-gcp.md`](../docs/database-gcp.md) e [`docs/environment-variables.md`](../docs/environment-variables.md).

Módulos externos não ficam nesta pasta: cada módulo gerado por `./scripts/new-module.sh` possui seu próprio diretório `k8s/` (veja [`templates/module/k8s/README.md`](../templates/module/k8s/README.md)).

```mermaid
flowchart LR
  U([Navegador]) --> I["Ingress nginx"]
  I -- "/api/**" --> G["gateway:8080"]
  I -- "/" --> F["frontend:80"]
  G --> A["auth-service:8081"]
  G --> R["registry-service:8082"]
  G --> C["core-service:8083"]
  G -. "/api/modules/{prefix}/**" .-> M["módulos (ex.: billing-module:8091)"]
  A & R & C --> P[(Postgres)]
```

---

## Pré-requisitos

- Cluster com controller **ingress-nginx** no namespace `ingress-nginx` (ou ajuste `base/networkpolicy.yaml`).
- **metrics-server** para HPA em produção.
- **cert-manager** com `ClusterIssuer` `letsencrypt-prod` para TLS em produção.
- `kubectl` ≥ 1.27 (com Kustomize v5 embutido).

---

## 1. Arquivos secretos locais obrigatórios (gitignored)

Ambos os overlays montam o Secret `olympus-secrets` via `secretGenerator` a partir de arquivos `secrets.env` **não versionados** (gitignored). Crie-os a partir dos modelos antes de rodar `kubectl apply`:

| Ambiente | Comandos exatos | O que preencher |
| --- | --- | --- |
| **dev** | `cp k8s/overlays/dev/secrets.env.example k8s/overlays/dev/secrets.env` | `DB_USERNAME`, `DB_PASSWORD`, `POSTGRES_PASSWORD` (igual a `DB_PASSWORD`), `OLYMPUS_INTERNAL_KEY`, `OLYMPUS_ROOT_PASSWORD`, `OLYMPUS_ENCRYPTION_KEY` (`openssl rand -base64 32`) |
| **prod** | `cp k8s/overlays/prod/secrets.env.example k8s/overlays/prod/secrets.env`<br/>`openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out k8s/overlays/prod/jwt-private-key.pem` | Senhas reais de produção + arquivo PEM da chave privada JWT (obrigatória para múltiplas réplicas de `auth-service`). Também ajuste `db-urls.yaml` e o host em `kustomization.yaml` |

> Jamais faça commit de `secrets.env` ou `*.pem` (ambos estão protegidos no `.gitignore`). Em pipelines reais de produção, prefira External Secrets / Sealed Secrets ou geração dinâmica a partir de um cofre de segredos.

---

## 2. Build e envio de imagens

```bash
TAG=1.0.0
REG=registry.example.com/olympus
for svc in auth-service registry-service core-service gateway; do
  docker build -f docker/service.Dockerfile --build-arg SERVICE=$svc -t olympus/$svc:latest -t $REG/$svc:$TAG .
  docker push $REG/$svc:$TAG
done
docker build -t olympus/frontend:latest -t $REG/frontend:$TAG ./frontend
docker push $REG/frontend:$TAG
```

- **Kind / Minikube:** `kind load docker-image olympus/<svc>:latest`.
- **Produção:** `cd k8s/overlays/prod && kustomize edit set image olympus/gateway=$REG/gateway:$TAG` (para cada imagem).

Os containers JVM rodam com usuário não-root (`1000:1000`) e `readOnlyRootFilesystem: true` (usando `emptyDir` em `/tmp` e PVC em `/data/files` no `core-service`).

---

## 3. Deploy

```bash
# Dev (Postgres no cluster, http://olympus.local)
kubectl apply -k k8s/overlays/dev
kubectl -n olympus-dev get pods -w

# Prod (Postgres gerenciado externo com bancos olympus_auth, olympus_registry e olympus_core já criados)
kubectl apply -k k8s/overlays/prod
```

Para apenas renderizar e inspecionar sem aplicar: `kubectl kustomize k8s/overlays/dev`.

---

## 4. Implantar um módulo no cluster

No repositório do módulo gerado por `./scripts/new-module.sh`, faça o build passando o token GitHub (`read:packages`) via BuildKit secret e aplique os manifestos `k8s/` do próprio módulo no mesmo namespace:

```bash
docker build --secret id=maven_settings,src="$HOME/.m2/settings.xml" -t olympus/billing-module:latest .
kubectl apply -k k8s -n olympus-dev
kubectl -n olympus-dev logs deploy/billing-module | grep "Register in Olympus"
# Na UI do Olympus → Módulos → cadastrar http://billing-module:8091
```

---

## Gestão de chaves, escalabilidade e hardening

- **`OLYMPUS_JWT_PRIVATE_KEY`:** injetada em produção via `jwt-private-key.pem` para garantir assinatura uniforme em todas as réplicas do `auth-service`.
- **`core-service`:** usa PVC `ReadWriteOnce` e estratégia `Recreate`; para escalar acima de 1 réplica troque para `ReadWriteMany` ou object storage.
- **Hardening:** `seccompProfile: RuntimeDefault`, `allowPrivilegeEscalation: false`, capabilities removidas, NetworkPolicies com negação padrão de entrada (apenas gateway/frontend aceitam tráfego do Ingress; serviços e Postgres aceitam apenas pods autorizados).

---

## Backup e restauração (cluster recriado a cada 90 dias)

Se o cluster é destruído periodicamente, o backup precisa **sair do cluster**. O core-service orquestra o backup da
plataforma (auth + registry + core + uploads + módulos que implementam o contrato) em um arquivo `.zip`
(ou `.zip.enc`, criptografado com senha: AES-256-GCM + PBKDF2). Guia funcional completo, formato do arquivo e
contrato dos módulos: [`docs/backup-restore.md`](../docs/backup-restore.md).

```mermaid
flowchart LR
  UI[UI Admin<br/>Backup e restauração] -- "/api/core/backups" --> IB[Ingress olympus-backups<br/>2 GB / 1 h / sem buffering]
  IB --> G[gateway:8080] --> C[core-service:8083]
  CJ[CronJob backup-cronjob] -- "/internal/backups<br/>X-Internal-Key (sem gateway)" --> C
  C --> V[(PVC core-backups<br/>/data/backups)]
  CJ --> X[(S3 / GCS / Azure / rclone)]
```

### O que a base (`k8s/base`) já traz

| Item | Detalhe |
|---|---|
| PVC `core-backups` (RWO, 20Gi) | Montado em `/data/backups` do core-service, **separado** do `core-files` (o diretório de backups não pode ficar dentro de `/data/files`). Dimensione para ≥ **2× o maior backup** (o restore extrai o arquivo em área temporária, então arquivo + conteúdo extraído coexistem) mais a retenção local (padrão 10 arquivos / 30 dias). |
| ConfigMap `olympus-config` | Novas chaves: `OLYMPUS_GATEWAY_URL` (forçar refresh das rotas após o restore), `OLYMPUS_BACKUPS_DIR`, `OLYMPUS_BACKUP_MAX_UPLOAD=2GB`, `OLYMPUS_BACKUP_RETENTION_COUNT=10`, `OLYMPUS_BACKUP_RETENTION_DAYS=30` (`OLYMPUS_AUTH_URL`/`OLYMPUS_REGISTRY_URL` já existiam). |
| Ingress `olympus-backups` | Segundo objeto Ingress **só** para o path `/api/core/backups`: `proxy-body-size: 2048m`, `proxy-read/send-timeout: 3600`, `proxy-request-buffering: "off"`, `proxy-buffering: "off"`. |
| NetworkPolicy | Sem alteração: pods `part-of=olympus` (core, CronJob) já alcançam gateway/auth/registry/core/módulos por `allow-olympus-internal`; o egress está aberto (bucket externo). |

**Por que um Ingress separado?** As annotations do ingress-nginx valem para todos os paths do objeto. Subir
`proxy-body-size`/timeouts no Ingress `olympus` liberaria 2 GB e 1 h para a API inteira (login, usuários, avatares…).
Dois Ingress para o mesmo host são mesclados pelo controller e o path mais longo (`/api/core/backups`) vence `/api`,
então o resto continua com 12m e timeouts padrão. No overlay prod o patch de host/TLS também cobre `olympus-backups`
(sem `cluster-issuer`, para não criar um segundo Certificate para o mesmo Secret). Fora do Kubernetes o mesmo escopo é
feito no `frontend/nginx/default.conf.template` (`location /api/core/backups`, `client_max_body_size 2048m`).
Se alterar `OLYMPUS_BACKUP_MAX_UPLOAD`, ajuste os três lugares juntos.

### Backup automático (componente opcional `backup-cronjob`)

Não faz parte dos overlays por padrão. Para habilitar no prod (detalhes em
[`components/backup-cronjob/README.md`](components/backup-cronjob/README.md)):

```bash
cd k8s/components/backup-cronjob
cp secrets.env.example    secrets.env       # OLYMPUS_BACKUP_PASSWORD (placeholder -> senha forte; ignorado pelo git)
cp s3-secrets.env.example s3-secrets.env    # AWS_ACCESS_KEY_ID / AWS_SECRET_ACCESS_KEY / AWS_DEFAULT_REGION
$EDITOR secrets.env s3-secrets.env
cd ../../overlays/prod
```

Em `overlays/prod/kustomization.yaml` (diretamente nesse overlay — o componente referencia o Secret `olympus-secrets`):

```yaml
components:
  - ../../components/backup-cronjob
patches:
  - target: { kind: ConfigMap, name: olympus-backup-config }
    patch: |-
      - op: replace
        path: /data/BACKUP_S3_URI
        value: s3://meu-bucket/olympus/prod/
```

```bash
kubectl kustomize k8s/overlays/prod        # conferir
kubectl apply -k k8s/overlays/prod
kubectl -n olympus create job --from=cronjob/olympus-backup backup-teste-$(date +%s)   # disparo manual
```

O CronJob roda todo dia às 02:00 (`America/Sao_Paulo`, `concurrencyPolicy: Forbid`): o initContainer `fetch` chama
`POST http://core-service:8083/internal/backups` (header `X-Internal-Key` do Secret `olympus-secrets`; resposta
síncrona com o `backupId`) e baixa `GET /internal/backups/{id}/download` para um emptyDir; o container `upload` envia o
arquivo ao bucket. O endpoint `/internal/**` nunca passa pelo gateway/Ingress.

| Secret | Chaves | Observação |
|---|---|---|
| `olympus-secrets` (já existe) | `OLYMPUS_INTERNAL_KEY` | autentica o CronJob no core |
| `olympus-backup` | `OLYMPUS_BACKUP_PASSWORD` | opcional; vazio = sem criptografia (não recomendado). **Guarde fora do cluster.** |
| `olympus-backup-s3` | `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_DEFAULT_REGION` | só escrita (`s3:PutObject`); prefira IRSA/Workload Identity |

**Destino externo.** Padrão: S3 (`amazon/aws-cli`, `aws s3 cp`; `BACKUP_S3_ENDPOINT` para MinIO/R2). Alternativas
prontas, que substituem o container `upload` (liste-as **depois** do `backup-cronjob` em `components:`):

| Destino | Componente | Comando usado |
|---|---|---|
| Google Cloud Storage | `../../components/backup-cronjob/alternatives/gcs` | `gcloud storage cp` (chave de service account em `gcs-key.json`) |
| Azure Blob | `../../components/backup-cronjob/alternatives/azure` | `az storage blob upload` (`azure-secrets.env`) |
| rclone (SFTP, B2, Drive…) | `../../components/backup-cronjob/alternatives/rclone` | `rclone copyto` (`rclone-secrets.env`) |

Cada alternativa traz `*.example` com placeholders; todos os arquivos reais (`secrets.env`, `*-secrets.env`,
`gcs-key.json`) estão no `.gitignore`. **Retenção no bucket:** o core só aplica retenção local; configure uma
*lifecycle rule* no bucket (S3 Lifecycle, GCS Object Lifecycle, Azure Lifecycle Management).

### Módulos sem contrato de backup: `pg_dump`

Cada módulo tem banco próprio. Os que implementam o contrato de backup entram no `.zip` da plataforma; os que não
implementam precisam do próprio dump. Exemplo pronto (CronJob com `postgres:17-alpine` + `pg_dump -Fc` + upload S3,
NetworkPolicy aditiva para o banco e equivalente em Docker Compose nos comentários):
[`examples/module-pgdump-cronjob.yaml`](examples/module-pgdump-cronjob.yaml).

```bash
# adapte nomes/Secrets/bucket e aplique no namespace do módulo
kubectl -n <namespace-do-modulo> apply -f k8s/examples/module-pgdump-cronjob.yaml
```

### Runbook: recuperar em um cluster novo

1. **Guarde fora do cluster, antes de precisar:** `OLYMPUS_ENCRYPTION_KEY` (sem ela as senhas SMTP dos tenants ficam
   ilegíveis), idealmente `OLYMPUS_JWT_PRIVATE_KEY`/`jwt-private-key.pem` (mantém os tokens válidos e a chave de
   assinatura estável), o restante do `secrets.env` e a **senha de criptografia do backup**.
2. No cluster novo, aplique o overlay com **os mesmos secrets**: `kubectl apply -k k8s/overlays/prod`
   (com o Postgres/bancos `olympus_*` vazios; o primeiro boot cria o schema e o `rootuser`).
3. Aguarde os pods: `kubectl -n olympus get pods -w` (todos `Ready`).
4. Entre como `rootuser` com a senha **inicial** (`OLYMPUS_ROOT_PASSWORD`).
5. Menu **Administração → Configurações** (`/settings`) → **Restaurar backup** → envie o arquivo (`.zip`/`.zip.enc`)
   baixado do bucket (`aws s3 cp s3://meu-bucket/olympus/prod/olympus-backup-….zip.enc .`; limite de 2 GB).
6. Informe a senha, rode o **dry-run** e confira o resumo/avisos.
7. Confirme o restore (digite exatamente `RESTAURAR BACKUP`; em inglês, `RESTORE BACKUP`) e aguarde o job terminar.
8. **Faça login de novo** com as credenciais que existiam **no backup** (usuários, grupos e tenants foram substituídos;
   a senha inicial do passo 4 deixa de valer se o backup tinha outra).
9. Suba os módulos (cada um com seu `docker compose`/`kubectl apply`); os cadastros já voltaram com o registry.
   Módulos sem contrato: restaure o `pg_dump` de cada um (`pg_restore --clean --if-exists`, veja o exemplo).
10. Valide: login, listas de usuários/grupos/tenants, auditoria e arquivos enviados. Opcional em dev/homologação:
    `BACKUP_SMOKE_CONFIRM=yes ./scripts/backup-smoke.sh` executa o ciclo completo (backup → restore ×2) contra a stack
    Docker; **nunca** o execute em produção (ele substitui os dados).
