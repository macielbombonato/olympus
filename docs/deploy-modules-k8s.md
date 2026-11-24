# Deploy de Módulos Externos no Kubernetes (GKE)

Guia completo para construir, publicar, implantar, atualizar, isolar e remover módulos independentes do Olympus no Kubernetes / Google Kubernetes Engine (GKE) — utilizando o módulo real **Vibe Manager** (`vm-module`, em `/Users/mbombonato/claude/olympus-vibemanager`) como referência concreta ao lado do molde oficial [`templates/module/`](../templates/module/).

> Pré-requisito de desenvolvimento do módulo: [`docs/module-authoring.md`](module-authoring.md).
> Backup de módulos: [`docs/backup-restore.md` §9](backup-restore.md#9-contrato-de-backup-para-módulos).

---

## Arquitetura de um módulo no Kubernetes (substituindo `olympus-net`)

No Docker Compose local, os módulos entram na rede externa `olympus-net`. No Kubernetes/GKE, **não existe `olympus-net`**: a descoberta acontece pelo **DNS interno do cluster** (`kube-dns` / CoreDNS) e o isolamento é garantido por **`NetworkPolicy`** (requer **Dataplane V2** no GKE) + **Service `ClusterIP`** sem nenhum `Ingress` próprio.

```mermaid
flowchart LR
  U([Navegador]) --> LB["Ingress / GKE Gateway<br/>(/api/modules/&lt;prefix&gt;/**)"]
  LB --> GW["gateway :8080"]
  GW -- "HTTP interno (DNS K8s)" --> MOD["Service ClusterIP<br/>vm-module :8090"]
  REG["registry-service :8082"] -. "GET /.well-known/module-manifest<br/>+ health (30s)" .-> MOD
  CORE["core-service :8083"] -. "POST /internal/olympus/backup/export|import" .-> MOD
  MOD -- "valida JWT + /me" --> AUTH["auth-service :8081"]
  MOD --> MDB[("vm-db :5432<br/>(StatefulSet PVC privado<br/>ou banco próprio no Cloud SQL)")]
```

---

## Exemplo real: como o Vibe Manager (`vm-module`) mapeia para K8s

Inspeção do repositório real `/Users/mbombonato/claude/olympus-vibemanager` revela as características exatas que os manifestos Kubernetes precisam refletir:

| Propriedade real no `vm-module` | Valor verificado | Tradução exata para Kubernetes / GKE |
| --- | --- | --- |
| **Chave / Prefix / Porta** | `KEY = "vm"`, `server.port = 8090` | `Service` `ClusterIP` `vm-module` na porta `8090`; Base URL no Olympus: `http://vm-module:8090` (mesmo namespace) |
| **Banco exclusivo + Flyway** | Postgres 17, database `vm`, usuário `vm`, migrations `V1__vibe_manager_schema.sql` e `V2__professional_platform_user_and_follow.sql` | `StatefulSet` `vm-db` + PVC `ReadWriteOnce` (`standard-rwo` no GKE) **ou** database `vm` exclusivo no Cloud SQL com usuário `vm_user` isolado |
| **Manifest & Permissões** | `VmManifest` (`/.well-known/module-manifest`), 13 telas/itens de menu, `VM_READ`, `VM_WRITE`, `VM_ADMIN` | Carregado automaticamente pelo `registry-service` ao cadastrar `http://vm-module:8090` |
| **Backup** | `BackupManifest` (`format = "vm-backup"`), contrato de backup integrado | Se expor o contrato da plataforma (`/internal/olympus/backup/...`), entra no `.zip.enc` de `/settings`; caso contrário, adicione um CronJob `pg_dump` (veja abaixo) |
| **SDK (`olympus-module-sdk`)** | `net.bombonato.olympus:olympus-module-sdk:1.0.0` (GitHub Packages) | No GKE/CI, o `Dockerfile` precisa baixar o SDK do GitHub Packages via BuildKit secret (`--secret id=github_token` ou `maven_settings`) |

> **Observação prática sobre o repositório `olympus-vibemanager`:** hoje ele possui apenas `docker-compose.yml` (ainda sem pasta `k8s/` própria e usando `additional_contexts: olympus-sdk` no Compose local). Para implantá-lo no GKE, copie [`templates/module/k8s/`](../templates/module/k8s/) para `k8s/` dentro do repo do módulo, adapte os nomes `example` → `vm` (`vm-module`, `vm-db`, banco `vm`, porta `8090`) e ajuste o `Dockerfile` para usar `--secret id=github_token` / `maven_settings` do GitHub Packages (já padrão nos módulos criados com `./scripts/new-module.sh`).

---

## Passo a passo para implantar um módulo no GKE

### 1. Build da imagem (`linux/amd64`) e push para o Artifact Registry

> **Atenção:** o `GITHUB_TOKEN` (PAT com escopo `read:packages`) **nunca** deve virar `ARG` ou `ENV` do `Dockerfile` — use **sempre BuildKit secret** (`--secret id=...`) como configurado no [`templates/module/Dockerfile`](../templates/module/Dockerfile). Em Mac Apple Silicon, force `--platform linux/amd64`.

```bash
# Dentro do repositório do módulo (ex.: ../olympus-billing)
export PROJECT_ID="seu-projeto-gcp"
export REGION="southamerica-east1"
export REG="${REGION}-docker.pkg.dev/${PROJECT_ID}/olympus"
export MODULE="billing-module"
export TAG="1.0.0"

gcloud auth configure-docker "${REGION}-docker.pkg.dev" --quiet

# Opção A: usando ~/.m2/settings.xml (com server id "github")
docker buildx build --platform linux/amd64 \
  --secret id=maven_settings,src="$HOME/.m2/settings.xml" \
  -t "${REG}/${MODULE}:${TAG}" \
  --push .

# Opção B: usando variável GITHUB_TOKEN (PAT read:packages)
# GITHUB_TOKEN=ghp_... docker buildx build --platform linux/amd64 --secret id=github_token -t "${REG}/${MODULE}:${TAG}" --push .
```

*(Dica para CI/CD e produção: fixe `<olympus.sdk.version>` ou `--build-arg OLYMPUS_SDK_VERSION=1.0.0` para evitar surpresas com `latest`.)*

---

### 2. Escolher onde o banco do módulo vai rodar

| Opção | Como funciona | Prós | Contras / Cuidado nos 90 dias |
| --- | --- | --- | --- |
| **Opção 1 — `StatefulSet` no cluster (`k8s/db.yaml` do template)** | Sobe um pod `postgres:17.12-alpine` + PVC `standard-rwo` exclusivo do módulo, protegido por `NetworkPolicy` que libera `:5432` **só** para o pod do módulo. | Zero acoplamento; criação imediata com `kubectl apply -k k8s`; fácil de replicar por módulo | **O PVC é apagado junto com o cluster aos 90 dias.** Exige que o módulo implemente o [contrato de backup da plataforma](backup-restore.md#9-contrato-de-backup-para-módulos) **ou** tenha `pg_dump` próprio externo ([`k8s/examples/module-pgdump-cronjob.yaml`](../k8s/examples/module-pgdump-cronjob.yaml)). |
| **Opção 2 — Database exclusivo no Cloud SQL** | Cria um database próprio (ex.: `billing`) e um usuário próprio (ex.: `billing_user`, sem acesso a `olympus_*`) na instância Cloud SQL, apontando `DB_URL` do módulo (via IP privado ou sidecar `cloud-sql-proxy`). | Sobrevive à destruição do cluster aos 90 dias + backups automáticos GCP | Requer criar o DB/usuário no Cloud SQL e configurar `DB_URL`/`ServiceAccount` (se usar Auth Proxy). |

> **Regra arquitetural inegociável:** nunca aponte o módulo para `olympus_auth`, `olympus_registry` ou `olympus_core` (o `PlatformDatabaseGuard` do SDK bloqueia a inicialização se detectar tabelas da plataforma).

---

### 3. Mesmo namespace (`olympus`) vs Namespace separado (`olympus-mod-<key>`)

Por padrão, **`templates/module/k8s/kustomization.yaml` não define `namespace:`** justamente para você aplicar o módulo no **mesmo namespace** da plataforma (`olympus` em prod, `olympus-dev` em dev):

| Aspecto | **Mesmo namespace (`-n olympus`) — Recomendado** | **Namespace separado (ex.: `-n olympus-vm`)** |
| --- | --- | --- |
| **Base URL no registro do Olympus** | `http://billing-module:8091` | `http://billing-module.olympus-vm.svc.cluster.local:8091` |
| **Variáveis `OLYMPUS_JWKS_URI` e `OLYMPUS_PLATFORM_URL` no módulo** | `http://auth-service:8081/.well-known/jwks.json` e `http://auth-service:8081` | `http://auth-service.olympus.svc.cluster.local:8081/.well-known/jwks.json` e `http://auth-service.olympus.svc.cluster.local:8081` |
| **`NetworkPolicy`** | Já funciona sem alteração! (`app.kubernetes.io/part-of: olympus` + `component: module` já batem com `allow-olympus-internal` e `allow-<key>-module-from-olympus`) | **Exige editar a `NetworkPolicy` nos dois namespaces** adicionando `namespaceSelector` (veja o exemplo abaixo) |

<details>
<summary>Exemplo de <code>NetworkPolicy</code> cross-namespace (somente se optar por namespaces separados)</summary>

No namespace do módulo (`olympus-vm`), permita que apenas o namespace `olympus` alcance o módulo na porta `8090`:

```yaml
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: allow-vm-module-from-olympus-ns
  namespace: olympus-vm
spec:
  podSelector:
    matchLabels:
      app.kubernetes.io/name: vm-module
  policyTypes: ["Ingress"]
  ingress:
    - from:
        - namespaceSelector:
            matchLabels:
              kubernetes.io/metadata.name: olympus
          podSelector:
            matchLabels:
              app.kubernetes.io/part-of: olympus
      ports:
        - port: 8090
          protocol: TCP
```

E no namespace `olympus`, crie uma regra permitindo que pods do namespace `olympus-vm` alcancem `auth-service:8081` (JWKS e `/me` do `PlatformClient`).

</details>

---

### 4. Preparar credenciais e imagem em `k8s/` do módulo e aplicar

No repositório do módulo (gerado com `./scripts/new-module.sh`):

1. **Troque os literais de dev pelo arquivo gitignored `db-secrets.env`:**
   ```bash
   cp k8s/db-secrets.env.example k8s/db-secrets.env
   # Edite k8s/db-secrets.env trocando DB_PASSWORD por uma senha forte (openssl rand -base64 24)
   ```
   Em `k8s/kustomization.yaml`:
   ```yaml
   secretGenerator:
     - name: billing-db
       envs:
         - db-secrets.env

   images:
     - name: olympus/billing-module
       newName: southamerica-east1-docker.pkg.dev/seu-projeto-gcp/olympus/billing-module
       newTag: 1.0.0
   ```
   *(Se usar **GKE Autopilot**, ajuste `resources.limits.memory` em `k8s/db.yaml` de `384Mi` para `512Mi` e `cpu.requests` de `50m` para `250m`.)*

2. **Aplique no mesmo namespace da plataforma (`olympus`):**
   ```bash
   kubectl kustomize k8s | less
   kubectl apply -k k8s -n olympus
   kubectl -n olympus rollout status statefulset/billing-db
   kubectl -n olympus rollout status deploy/billing-module
   kubectl -n olympus logs deploy/billing-module | grep "Register in Olympus"
   ```
   A saída deve exibir: `Register in Olympus with base URL: http://billing-module:8091`.

3. **Confirme que NÃO há exposição direta para fora do cluster:**
   - `k8s/module.yaml` cria apenas `Service` do tipo padrão **`ClusterIP`** (sem `LoadBalancer`, `NodePort` ou `Ingress`).
   - A `NetworkPolicy` `allow-billing-module-from-olympus` bloqueia qualquer conexão direta externa que não venha de pods com `part-of=olympus` (como `gateway`, `registry-service`, `core-service`).

---

### 5. Registrar o módulo no admin do Olympus e validar

1. Entre no Olympus (`https://olympus.sua-empresa.com`) como administrador / `rootuser`.
2. Abra **Administração → Módulos → Registrar módulo**.
3. Preencha:
   - **Base URL**: `http://billing-module:8091` (ou `http://vm-module:8090` para o Vibe Manager; use o FQDN `.svc.cluster.local` apenas se estiver em outro namespace).
   - Clique em **Buscar manifest** (`GET http://billing-module:8091/.well-known/module-manifest`).
4. Confira key, prefixo, itens de menu, permissões e ícone, e clique em **Salvar**.
5. Aguarde até `10s` (`OLYMPUS_ROUTES_REFRESH=PT10S`) para o `gateway` atualizar as rotas dinâmicas.
6. Em **Grupos** (ou **Usuários**), conceda as permissões do módulo (ex.: `BILLING_READ`, `BILLING_WRITE` — o `rootuser` já enxerga sem configurar) e recarregue a página.
7. Teste abrir o módulo no menu lateral (carrega no iframe via `/api/modules/<prefix>/ui/index.html`) e confira o status `UP` na tela de Módulos (checagem periódica do `registry-service` a cada `OLYMPUS_HEALTH_INTERVAL=PT30S`).

---

### 6. Atualização, Rollback e Remoção de módulos

```bash
# Atualizar versão de um módulo (rolling update sem afetar plataforma ou outros módulos):
cd k8s && kustomize edit set image olympus/billing-module=${REG}/billing-module:1.1.0 && cd ..
kubectl apply -k k8s -n olympus
kubectl -n olympus rollout status deploy/billing-module

# Rollback imediato se a nova versão falhar:
kubectl -n olympus rollout undo deploy/billing-module

# Remover completamente um módulo do cluster:
# 1) Primeiro desative/remova o módulo na UI do Olympus (Administração -> Módulos) para limpar a rota e menu
# 2) Depois remova os objetos Kubernetes do módulo:
kubectl delete -k k8s -n olympus
# 3) ATENÇÃO: StatefulSets não removem o PVC automaticamente! Só delete o PVC se tiver certeza que quer apagar o banco do módulo:
kubectl -n olympus delete pvc -l app.kubernetes.io/name=billing-db
```

---

### 7. Por que uma falha de módulo não derruba o Olympus

- **Banco isolado:** uma migration errada ou queda de `vm-db` trava apenas o pod de `vm-module`; `olympus_auth`, `olympus_registry`, `olympus_core` e outros módulos continuam intactos.
- **Polling assíncrono no `gateway` e `registry`:** se `billing-module` ficar indisponível, o `registry-service` marca o módulo como `DOWN`, o `gateway` responde erro controlado via `ModuleUnavailableFilter` apenas nas rotas `/api/modules/<prefix>/**`, e toda a plataforma (`login`, `core`, demais módulos) segue 100% operacional.
- **Limites de CPU/memória + `readOnlyRootFilesystem`:** um pico de memória em um módulo dispara OOM kill apenas no container daquele módulo (`-XX:+ExitOnOutOfMemoryError`).

---

## O que foi ajustado em `templates/module` para o GKE

1. `templates/module/k8s/module.yaml`: restaurado `-XX:+ExitOnOutOfMemoryError` em `JAVA_TOOL_OPTIONS`.
2. `templates/module/k8s/db.yaml`: adicionado `startupProbe` (evita matar `initdb` lento em GCE Persistent Disk) e `fsGroupChangePolicy: OnRootMismatch`.
3. `templates/module/k8s/db-secrets.env.example`: adicionado o arquivo modelo mencionado nos comentários de `kustomization.yaml` (com `scripts/new-module.sh` atualizado para preencher `*.env.example`).

---

## Checklist rápido de deploy de módulo no K8s

- [ ] Imagem compilada com `--platform linux/amd64` e publicada no Artifact Registry (`<REGION>-docker.pkg.dev/<PROJECT_ID>/olympus/<key>-module:<TAG>`), sem token em `ARG`/`ENV`.
- [ ] Banco exclusivo do módulo provisionado (`db.yaml` com `db-secrets.env`, ou database próprio no Cloud SQL).
- [ ] `Service` do tipo `ClusterIP` (sem `Ingress` próprio, sem `LoadBalancer`, sem `NodePort`).
- [ ] Labels `app.kubernetes.io/part-of: olympus` e `app.kubernetes.io/component: module` presentes no `Deployment` e nos pods.
- [ ] `NetworkPolicy` liberando apenas entrada de `part-of=olympus` na porta do módulo e `:5432` no banco apenas para o módulo.
- [ ] Base URL (`http://<key>-module:<port>`) registrada na UI **Módulos → Registrar módulo** e testada após `10s`.
- [ ] Estratégia de backup validada: contrato de backup da plataforma implementado **ou** `pg_dump` agendado (veja [`k8s/examples/module-pgdump-cronjob.yaml`](../k8s/examples/module-pgdump-cronjob.yaml)).

---

## Prompt pronto para assistente de IA gerar manifestos K8s de um módulo existente

Use este prompt quando quiser gerar ou atualizar os manifestos `k8s/` de um módulo externo (por exemplo, o `olympus-vibemanager`) mantendo 100% de aderência às regras de segurança e `kube-linter` do Olympus:

```text
Você está no repositório de um módulo independente da plataforma Olympus (Java 21 + Spring Boot 3.5 + Flyway + PostgreSQL próprio + olympus-module-sdk).
Leia o `pom.xml`, `src/main/resources/application.yml`, o `Dockerfile`, a classe `*Manifest.java` e o `docker-compose.yml` deste repositório, e também consulte o template oficial do Olympus em `templates/module/k8s/` (do repositório `olympus`).

Gere (ou atualize) a pasta `k8s/` deste módulo para deploy em Kubernetes / Google Kubernetes Engine (GKE) seguindo exatamente estas regras obrigatórias:
1. Arquivos a gerar: `k8s/kustomization.yaml`, `k8s/module.yaml`, `k8s/db.yaml`, `k8s/db-secrets.env.example` (e garantir que `k8s/db-secrets.env` está no `.gitignore`) e `k8s/README.md`.
2. Sem `namespace:` fixo no `kustomization.yaml`, para permitir deploy com `kubectl apply -k k8s -n olympus` no mesmo namespace da plataforma.
3. `Deployment` e `Service` (`ClusterIP`, SEM `Ingress`, SEM `LoadBalancer`, SEM `NodePort`) usando exatamente a porta e a key reais do módulo (ex.: `vm-module` na porta `8090`), com labels `app.kubernetes.io/name`, `app.kubernetes.io/part-of: olympus` e `app.kubernetes.io/component: module`.
4. `securityContext` endurecido no Pod e Container: `automountServiceAccountToken: false`, `runAsNonRoot: true`, `runAsUser: 1000` (app) / `70` (postgres:17.12-alpine), `fsGroup`, `fsGroupChangePolicy: OnRootMismatch`, `seccompProfile: RuntimeDefault`, `allowPrivilegeEscalation: false`, `readOnlyRootFilesystem: true`, `capabilities.drop: ["ALL"]`, `emptyDir` para `/tmp` (e `/run/postgresql` no banco), `JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"`.
5. `startupProbe`, `livenessProbe` e `readinessProbe` no módulo (`/actuator/health/liveness` e `/actuator/health/readiness`) e no Postgres (`pg_isready`), além de `resources.requests` e `resources.limits` (CPU e memória) em todos os containers. Se o destino incluir GKE Autopilot, usar memória >= 512Mi e CPU >= 250m.
6. Banco próprio isolado (`StatefulSet` + PVC `ReadWriteOnce` com `PGDATA=/var/lib/postgresql/data/pgdata`, ou documentar como apontar para um database exclusivo no Cloud SQL sem nunca tocar em `olympus_*`).
7. `NetworkPolicy` dupla: (a) permitindo ingresso na porta do módulo somente de pods com `app.kubernetes.io/part-of: olympus`; (b) permitindo ingresso na porta `5432` do banco somente dos pods deste módulo.
8. Valide tudo com `kubectl kustomize k8s` usando cópia temporária de `db-secrets.env.example` e informe a Base URL exata para cadastrar em Módulos -> Registrar módulo (`http://<nome-do-service>:<porta>`).
```
