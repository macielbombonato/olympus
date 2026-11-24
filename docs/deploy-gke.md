# Guia de Deploy no Google Kubernetes Engine (GKE)

Passo a passo completo, do zero até a plataforma funcionando em HTTPS, pensado para execução pelo **Console do Google Cloud (clique a clique)** e acompanhado dos comandos equivalentes em **`gcloud` / `kubectl`**. Inclui o procedimento de **recriação do cluster a cada ~90 dias** preservando dados com backup/restauração.

> Pré-leitura recomendada:
> - [`docs/gke-readiness-report.md`](gke-readiness-report.md) (auditoria de prontidão, pontos de atenção e decisões)
> - [`docs/database-gcp.md`](database-gcp.md) (Postgres in-cluster vs Cloud SQL)
> - [`docs/environment-variables.md`](environment-variables.md) (todas as variáveis e geração de segredos)

---

## Visão geral do fluxo de implantação

```mermaid
flowchart LR
  P1["1. Projeto & Billing<br/>+ APIs GCP"] --> P2["2. Artifact Registry<br/>+ Build & Push (amd64)"]
  P2 --> P3["3. Banco de dados<br/>Cloud SQL (recomendado)"]
  P3 --> P4["4. Cluster GKE<br/>(Standard + Dataplane V2<br/>+ Workload Identity)"]
  P4 --> P5["5. Ingress / Gateway<br/>+ IP Estático + DNS + TLS"]
  P5 --> P6["6. Secrets + Kustomize<br/>kubectl apply -k"]
  P6 --> P7["7. Validação fim-a-fim<br/>+ Backup GCS (/settings)"]
  P7 -. "~90 dias" .-> P8["8. Backup -> Novo Cluster<br/>-> Restore"]
```

---

## Passo 1 — Criar (ou selecionar) Projeto e vincular Faturamento (Billing)

### Console do GCP (clique a clique)

1. Acesse [https://console.cloud.google.com/](https://console.cloud.google.com/) e faça login com sua conta Google.
2. Na barra azul/branca no topo, clique no seletor de projetos (à esquerda de **Pesquisar**).
3. Clique em **Novo projeto** (*New Project*) — ou selecione um projeto existente.
4. Informe um **Nome do projeto** (ex.: `olympus-prod`), anote o **ID do projeto** gerado abaixo do campo (usaremos como `PROJECT_ID`), selecione a **Organização** (se houver) e clique em **Criar**.
5. Abra o menu lateral (**☰**) → **Faturamento** (*Billing*) → se o projeto ainda não estiver vinculado a uma conta de faturamento, clique em **Vincular uma conta de faturamento** e selecione a conta ativa.

### Equivalente CLI (`gcloud`)

```bash
export PROJECT_ID="olympus-prod-123456"   # substitua pelo seu ID único
export REGION="southamerica-east1"       # São Paulo (ou us-central1)
export ZONE="southamerica-east1-a"

gcloud projects create "$PROJECT_ID" --name="Olympus Prod"
gcloud config set project "$PROJECT_ID"
# Liste suas contas de faturamento e vincule a ativa:
gcloud billing accounts list
gcloud billing projects link "$PROJECT_ID" --billing-account="XXXXXX-XXXXXX-XXXXXX"
```

---

## Passo 2 — Habilitar as APIs necessárias

| API | Nome técnico (`gcloud`) | Para que serve no Olympus |
| --- | --- | --- |
| **Kubernetes Engine API** | `container.googleapis.com` | Criar e gerenciar o cluster GKE |
| **Artifact Registry API** | `artifactregistry.googleapis.com` | Guardar as imagens Docker privadas (`auth`, `registry`, `core`, `gateway`, `frontend` e módulos) |
| **Compute Engine API** | `compute.googleapis.com` | VMs dos nós, Persistent Disks (`standard-rwo`) e reserva de IPs estáticos |
| **Cloud SQL Admin API** | `sqladmin.googleapis.com` | Gerenciar o PostgreSQL no Cloud SQL e conectar o Auth Proxy |
| **Service Networking API** | `servicenetworking.googleapis.com` | Necessária se usar **IP Privado** no Cloud SQL |
| **Cloud Build API** *(opcional)* | `cloudbuild.googleapis.com` | Fazer build das imagens direto no GCP (sem Docker local) |
| **Secret Manager API** *(opcional)* | `secretmanager.googleapis.com` | Guardar `secrets.env` / `jwt-private-key.pem` fora do cluster para os ciclos de 90 dias |
| **Certificate Manager / Cloud DNS** *(se usar Gateway API / DNS no GCP)* | `certificatemanager.googleapis.com`, `dns.googleapis.com` | Certificados TLS gerenciados pelo Google e zona DNS |

### Console do GCP (clique a clique)

1. Menu **☰ → APIs e serviços → Biblioteca** (*Library*).
2. Pesquise pelo nome de cada API da tabela acima (começando por **Kubernetes Engine API** e **Artifact Registry API**), clique no card e clique em **Ativar** (*Enable*).

### Equivalente CLI (`gcloud`)

```bash
gcloud services enable \
  container.googleapis.com \
  artifactregistry.googleapis.com \
  compute.googleapis.com \
  sqladmin.googleapis.com \
  servicenetworking.googleapis.com \
  cloudbuild.googleapis.com \
  secretmanager.googleapis.com \
  certificatemanager.googleapis.com \
  dns.googleapis.com \
  --project="$PROJECT_ID"
```

---

## Passo 3 — Criar repositório no Artifact Registry

### Console do GCP (clique a clique)

1. Menu **☰ → CI/CD → Artifact Registry → Repositórios** (*Repositories*).
2. Clique em **+ Criar repositório**.
3. Preencha:
   - **Nome**: `olympus`
   - **Formato**: `Docker`
   - **Modo**: `Padrão` (*Standard*)
   - **Tipo de local**: `Região` → escolha a mesma região do cluster (ex.: `southamerica-east1`).
4. Clique em **Criar**.
5. Seu endereço base de imagens será:
   `southamerica-east1-docker.pkg.dev/<PROJECT_ID>/olympus/<servico>:<TAG>`

### Equivalente CLI (`gcloud`)

```bash
gcloud artifacts repositories create olympus \
  --repository-format=docker \
  --location="$REGION" \
  --description="Imagens Docker da plataforma e módulos Olympus" \
  --project="$PROJECT_ID"
```

---

## Passo 4 — Build e Push das 5 imagens (`auth`, `registry`, `core`, `gateway`, `frontend`)

> **Atenção importante para Mac Apple Silicon (M1/M2/M3/M4):**
> O `docker build` padrão no Mac gera imagens `linux/arm64`, que falham nos nós `amd64` padrão do GKE com **`exec format error` (`CrashLoopBackOff`)**. Sempre compile especificando `--platform linux/amd64` (via `docker buildx`) **ou** rode o build no **Cloud Shell / Cloud Build / GitHub Actions** (todos rodam nativamente em `linux/amd64`).

### Comparação das opções de build

| Opção | Quando usar | Prós | Contras |
| --- | --- | --- | --- |
| **1. Cloud Shell** *(no navegador GCP)* | Primeiro deploy manual sem depender de Docker local | Já vem com `docker`, `gcloud`, `kubectl` autenticados e arquitetura `amd64`; contorna bloqueio local de Docker/EDR | Sessão expira após inatividade (o código precisa ser clonado ou enviado) |
| **2. Cloud Build** (`gcloud builds submit`) | Build reprodutível direto na nuvem GCP | Zero uso da máquina local; cache/logs centralizados no GCP | Exige ativar Cloud Build API e pequeno custo por minuto além da cota gratuita diária |
| **3. GitHub Actions** | Automação contínua por tag/commit na `main` | Publica tags imutáveis (`v1.0.0`, SHA) a cada release | Exige configurar Workload Identity Federation (ou chave JSON) como secret no GitHub |

### Opção 1 — Build e Push via Cloud Shell (ou terminal local `linux/amd64`)

1. No Console do GCP, clique no ícone **`>_` (Ativar o Cloud Shell)** no canto superior direito.
2. Clone o repositório (ou faça `docker buildx` local se o Docker não estiver restrito na sua máquina):

```bash
git clone https://github.com/macielbombonato/olympus.git
cd olympus

export PROJECT_ID="seu-projeto-gcp"
export REGION="southamerica-east1"
export REG="${REGION}-docker.pkg.dev/${PROJECT_ID}/olympus"
export TAG="1.0.0"   # use uma tag imutável (nunca :latest em produção)

gcloud auth configure-docker "${REGION}-docker.pkg.dev" --quiet

# Se estiver rodando em Mac Apple Silicon, use `docker buildx build --platform linux/amd64 --push`
# No Cloud Shell (Linux amd64), `docker build` + `docker push` funcionam diretamente:
for svc in auth-service registry-service core-service gateway; do
  docker build --platform linux/amd64 \
    -f docker/service.Dockerfile \
    --build-arg SERVICE="$svc" \
    -t "${REG}/${svc}:${TAG}" .
  docker push "${REG}/${svc}:${TAG}"
done

docker build --platform linux/amd64 \
  -t "${REG}/frontend:${TAG}" ./frontend
docker push "${REG}/frontend:${TAG}"
```

### Opção 2 — Build remoto via Cloud Build (sem Docker na máquina local)

```bash
export PROJECT_ID="seu-projeto-gcp"
export REGION="southamerica-east1"
export REG="${REGION}-docker.pkg.dev/${PROJECT_ID}/olympus"
export TAG="1.0.0"

# Frontend tem Dockerfile direto na pasta ./frontend:
gcloud builds submit ./frontend \
  --tag="${REG}/frontend:${TAG}" \
  --project="$PROJECT_ID"

# Para os 4 serviços Java (usam docker/service.Dockerfile com --build-arg SERVICE=...):
for svc in auth-service registry-service core-service gateway; do
  cat >/tmp/cloudbuild-${svc}.yaml <<EOF
steps:
  - name: 'gcr.io/cloud-builders/docker'
    args: ['build', '-f', 'docker/service.Dockerfile', '--build-arg', 'SERVICE=${svc}', '-t', '${REG}/${svc}:${TAG}', '.']
images: ['${REG}/${svc}:${TAG}']
EOF
  gcloud builds submit . \
    --config="/tmp/cloudbuild-${svc}.yaml" \
    --project="$PROJECT_ID"
done
```

### Opção 3 — GitHub Actions (conceito, sem alterar workflows atuais)

Caso queira automatizar o build no GitHub sem mexer em `quality-security.yml`: crie um workflow separado (ex.: `deploy-images.yml` acionado por tag `v*`) usando `google-github-actions/auth@v2` (Workload Identity Federation conectado ao repositório GitHub), `google-github-actions/setup-gcloud@v2` e `docker/build-push-action` enviando para `${REGION}-docker.pkg.dev/${PROJECT_ID}/olympus/<svc>:${{ github.ref_name }}`.

---

## Passo 5 — Criar o cluster GKE (Autopilot vs Standard)

### Comparação GKE Standard vs GKE Autopilot para o Olympus

| Critério | **GKE Standard (Recomendado)** | **GKE Autopilot** |
| --- | --- | --- |
| **Compatibilidade imediata com os manifests** | **100% compatível** com `k8s/overlays/prod` e `cloudsql` sem editar limites | **Exige ajuste** nos patches de recursos: `frontend` (`128Mi`) e `templates/module/k8s/db.yaml` (`384Mi`) ficam abaixo do mínimo `512Mi` do Autopilot |
| **NetworkPolicy (`default-deny-ingress`)** | Precisa marcar explicitamente **Dataplane V2** na criação | Dataplane V2 já vem ativado por padrão |
| **Workload Identity (Cloud SQL Proxy)** | Precisa ativar Workload Identity no cluster e no node pool | Ativado por padrão |
| **Instalar `ingress-nginx` + `cert-manager`** | Funciona sem restrições | Funciona (mas admission webhooks/resources têm mínimos por pod) |
| **Custo típico (2–3 nós `e2-standard-4` zonais)** | **Previsível** (~US$ 95–190/mês p/ 1–2 nós `e2-standard-4`, ou menor com Spot/e2-standard-2 em dev) | Cobra **por vCPU/RAM/disco alocado por pod** (costuma sair mais caro quando cada pod precisa de mínimo `512Mi`/`250m`) |
| **Esforço em recriação a cada 90 dias** | Um comando `gcloud container clusters create` (ou Terraform) | Um comando `gcloud container clusters create-auto` |

**Recomendação justificada:** comece com **GKE Standard** (zonal para custo menor, 2 nós `e2-standard-4` com autoscale 2–4, **Dataplane V2** e **Workload Identity** ativados). Motivos:
1. Todos os requests/limits atuais de `k8s/overlays/prod` e `cloudsql` (incluindo `frontend` `128Mi` e Postgres/módulos) sobem sem rejeição do webhook do Autopilot.
2. Permite subir `ingress-nginx` + `cert-manager` ou testar módulos sem surpresa de limites mínimos de CPU/RAM.
3. O próprio Olympus possui `HPA`, `PDB`, `seccompProfile: RuntimeDefault`, `runAsNonRoot` e `readOnlyRootFilesystem`, trazendo a disciplina de segurança sem precisar das restrições de faturamento do Autopilot.

*(Se preferir usar **Autopilot**, adicione um patch aumentando `frontend` para `requests/limits memory: 512Mi`, `cpu: 250m` e `templates/module/k8s/db.yaml` para `memory: 512Mi`, `cpu: 250m`.)*

### Criar cluster GKE Standard no Console do GCP (clique a clique)

1. Menu **☰ → Kubernetes Engine → Clusters**.
2. Clique em **+ Criar** (*Create*).
3. Se abrir no modo Autopilot, clique no topo ou botão **Mudar para o cluster Standard** (*Switch to Standard cluster*).
4. **Noções básicas do cluster**:
   - **Nome**: `olympus-cluster`
   - **Tipo de local**: **Zonal** (ex.: `southamerica-east1-a`) para menor custo, ou **Regional** (3 zonas) se quiser alta disponibilidade de control plane e nós.
   - **Canal de lançamento**: `Regular` (garante Kubernetes ≥ 1.29 para o sidecar nativo `cloud-sql-proxy`).
5. **Pool padrão (`default-pool`) → Nós**:
   - **Tamanho**: `2` nós (ou `3` para distribuir réplicas; habilite **Escalonamento automático do cluster** de `2` a `4`).
   - **Tipo de máquina**: `e2-standard-4` (4 vCPU, 16 GB RAM por nó — comporta com folga 2 réplicas de cada serviço + módulos + Ingress).
   - **Tipo de disco de inicialização**: `pd-balanced`, `100 GB`.
6. **Segurança** (em **Cluster → Segurança** — **CRÍTICO**):
   - Marque **Habilitar a Federação de Identidade da Carga de Trabalho para GKE** (*Enable Workload Identity*).
   - Em **Node pool → Segurança**, confirme que **Metadata do GKE** (*GKE Metadata Server*) está marcado (vem junto quando Workload Identity está ligado no cluster).
7. **Rede** (em **Cluster → Rede** — **CRÍTICO**):
   - Confirme **Cluster nativo da VPC** (*VPC-native*) ativado.
   - **Dataplane V2**: marque **Ativar o GKE Dataplane V2** (*Enable Dataplane V2*) — **obrigatório** para que as `NetworkPolicy` do Olympus (`default-deny-ingress`, isolamento de módulos e Postgres) sejam aplicadas!
8. Clique em **Criar** e aguarde 5–8 minutos até o cluster ficar verde.

### Equivalente CLI (`gcloud`)

```bash
gcloud container clusters create olympus-cluster \
  --project="$PROJECT_ID" \
  --zone="$ZONE" \
  --release-channel=regular \
  --machine-type=e2-standard-4 \
  --num-nodes=2 \
  --enable-autoscaling --min-nodes=2 --max-nodes=4 \
  --enable-ip-alias \
  --enable-dataplane-v2 \
  --workload-pool="${PROJECT_ID}.svc.id.goog" \
  --enable-shielded-nodes
```

---

## Passo 6 — Configurar acesso do `kubectl`

### Console do GCP

Na lista de clusters do GKE, clique nos **⋮ (três pontos)** à direita de `olympus-cluster` → **Conectar** (*Connect*) → copie o comando exibido e execute no seu terminal (ou clique em **Executar no Cloud Shell**).

### Equivalente CLI

```bash
gcloud container clusters get-credentials olympus-cluster \
  --zone="$ZONE" \
  --project="$PROJECT_ID"

kubectl get nodes   # deve listar os nós com status Ready
```

---

## Passo 7 — Preparar o banco de dados (Cloud SQL recomendado)

Siga [`docs/database-gcp.md`](database-gcp.md) para criar a instância `olympus-pg`, os bancos `olympus_auth`, `olympus_registry`, `olympus_core`, o usuário `olympus` e o vínculo de **Workload Identity** para `olympus-cloudsql` (se usar o overlay `k8s/overlays/cloudsql/`).

---

## Passo 8 — IP Estático, DNS, Ingress / GKE Gateway API e Certificado TLS

Você tem **duas opções** válidas para expor o Olympus em HTTPS no GKE. Escolha **uma** delas:

| Critério | **Opção A: `ingress-nginx` + `cert-manager` (Recomendada para começar rápido)** | **Opção B: GKE Gateway API (`gke-l7-global-external-managed`)** |
| --- | --- | --- |
| **Compatibilidade com `k8s/overlays/prod` e `cloudsql`** | **100% pronta** sem alterar `base/ingress.yaml`, `ingress-backups.yaml` nem `networkpolicy.yaml` | Exige substituir os objetos `Ingress` por `Gateway` + `HTTPRoute` + `GCPBackendPolicy` + `HealthCheckPolicy` e liberar probes do Google na `NetworkPolicy` |
| **Upload de backup 2 GB (`/api/core/backups`)** | Funciona direto via Ingress dedicado `olympus-backups` (`2048m`, `3600s`, sem buffering) | Requer `GCPBackendPolicy` com `timeoutSec: 3600` no backend do gateway |
| **Certificado TLS** | Let's Encrypt automático via `cert-manager` | Google-managed Certificate via Certificate Manager / DNS auth |

> **Por que não usar o Ingress GCE clássico (`kubernetes.io/ingress.class: gce`)?**
> O controlador clássico `gce` cria **um Load Balancer separado para cada objeto `Ingress`** (quebrando a mesclagem entre `olympus` e `olympus-backups` no mesmo IP/host), ignora as annotations `nginx.ingress.kubernetes.io/*` (derrubando backups por timeout padrão de 30 s) e espera `HTTP 200` no path `/` durante o health check — o `gateway:8080` não serve `/` e falha sem `BackendConfig` customizado.

---

### Opção A (Recomendada): `ingress-nginx` + `cert-manager` + IP Estático Regional

#### A.1 — Reservar IP estático regional (Console clique a clique)

1. Menu **☰ → Rede VPC → Endereços IP** (*IP addresses*).
2. Clique em **+ Reservar endereço IP estático externo** (*Reserve external static IP address*).
3. Preencha:
   - **Nome**: `olympus-ingress-ip`
   - **Nível de rede**: `Premium`
   - **Tipo**: **Regional** *(obrigatório para Load Balancer de rede usado pelo `ingress-nginx`!)*
   - **Região**: a **mesma** do cluster GKE (ex.: `southamerica-east1`).
4. Clique em **Reservar** e anote o IP exibido (ex.: `34.95.XXX.YYY`).

```bash
gcloud compute addresses create olympus-ingress-ip \
  --region="$REGION" \
  --project="$PROJECT_ID"

INGRESS_IP=$(gcloud compute addresses describe olympus-ingress-ip --region="$REGION" --format='get(address)')
echo "IP estático do Ingress: $INGRESS_IP"
```

#### A.2 — Instalar `ingress-nginx` (no namespace `ingress-nginx`) e `cert-manager`

No Cloud Shell ou terminal conectado ao cluster (usando Helm ou manifestos oficiais; usando o namespace `ingress-nginx` exigido por `k8s/base/networkpolicy.yaml`):

```bash
# 1. Instalar ingress-nginx apontando para o IP estático reservado
helm repo add ingress-nginx https://kubernetes.github.io/ingress-nginx
helm repo update
helm upgrade --install ingress-nginx ingress-nginx/ingress-nginx \
  --namespace ingress-nginx --create-namespace \
  --set controller.service.loadBalancerIP="$INGRESS_IP" \
  --set controller.replicaCount=2

# 2. Instalar cert-manager (com CRDs)
helm repo add jetstack https://charts.jetstack.io
helm repo update
helm upgrade --install cert-manager jetstack/cert-manager \
  --namespace cert-manager --create-namespace \
  --set crds.enabled=true
```

#### A.3 — Configurar DNS e criar o `ClusterIssuer letsencrypt-prod`

1. No seu provedor de DNS (ou **Menu ☰ → Serviços de rede → Cloud DNS**): crie um registro **`A`** apontando seu domínio (ex.: `olympus.sua-empresa.com`) para `$INGRESS_IP`, com TTL curto (`300s`).
2. Aguarde a propagação (`dig +short olympus.sua-empresa.com` deve retornar `$INGRESS_IP`).
3. Crie o `ClusterIssuer` citado pelos overlays `prod` e `cloudsql`:

```bash
cat <<'EOF' | kubectl apply -f -
apiVersion: cert-manager.io/v1
kind: ClusterIssuer
metadata:
  name: letsencrypt-prod
spec:
  acme:
    server: https://acme-v02.api.letsencrypt.org/directory
    email: seu-email@sua-empresa.com   # ALTERE para seu e-mail
    privateKeySecretRef:
      name: letsencrypt-prod-account-key
    solvers:
      - http01:
          ingress:
            ingressClassName: nginx
EOF
```

---

### Opção B: GKE Gateway API (`gke-l7-global-external-managed`) + Certificado Gerenciado Google

Use esta opção se **não** quiser instalar `ingress-nginx` nem `cert-manager` dentro do cluster:

1. **Habilite a Gateway API no cluster GKE** (Console: **Cluster → Rede → Gateway API → Padrão**; ou CLI: `gcloud container clusters update olympus-cluster --zone="$ZONE" --gateway-api=standard`).
2. **Reserve um IP estático GLOBAL**:
   ```bash
   gcloud compute addresses create olympus-gateway-ip --global --project="$PROJECT_ID"
   ```
3. **Crie uma `NetworkPolicy` adicional no namespace `olympus`** permitindo que os health checks do Google (`35.191.0.0/16`, `130.211.0.0/22`) e a sub-rede proxy-only da sua VPC alcancem `gateway:8080` e `frontend:8080`:
   ```yaml
   apiVersion: networking.k8s.io/v1
   kind: NetworkPolicy
   metadata:
     name: allow-gclb-healthchecks-and-proxy
     namespace: olympus
   spec:
     podSelector:
       matchExpressions:
         - key: app.kubernetes.io/name
           operator: In
           values: ["gateway", "frontend"]
     policyTypes: ["Ingress"]
     ingress:
       - from:
           - ipBlock: { cidr: 35.191.0.0/16 }
           - ipBlock: { cidr: 130.211.0.0/22 }
           # Adicione também o CIDR da sua sub-rede proxy-only regional/global (ex.: 10.129.0.0/23)
         ports:
           - port: 8080
             protocol: TCP
   ```
4. **Configure `HealthCheckPolicy` explícita** para os dois backends (senão o GCLB tenta `GET /` na porta `8080` do `gateway` e recebe `404` → **502**!):
   - `frontend`: `GET /healthz` na porta `8080`
   - `gateway`: `GET /actuator/health/readiness` na porta `8080`
5. **Configure `GCPBackendPolicy` no `gateway`** definindo `timeoutSec: 3600` (para os downloads/uploads de backup até 2 GB em `/api/core/backups`), e um `HTTPRoute` roteando `/api/core/backups` → `gateway:8080`, `/api` → `gateway:8080` e `/` → `frontend:80`, vinculado a um `Gateway` (`gke-l7-global-external-managed`) usando certificado do Certificate Manager.

---

## Passo 9 — Configurar Secrets, ConfigMaps e aplicar o overlay (`kubectl apply -k`)

Escolha o overlay compatível com sua decisão de banco:
- **Cloud SQL Auth Proxy + Workload Identity (recomendado):** `k8s/overlays/cloudsql`
- **Cloud SQL IP Privado direto (ou outro Postgres gerenciado):** `k8s/overlays/prod`

1. **Ajuste o overlay escolhido** (exemplo com `k8s/overlays/cloudsql`):
   - Em `k8s/overlays/cloudsql/serviceaccount.yaml`: coloque o `PROJECT_ID` real.
   - Em `k8s/overlays/cloudsql/kustomization.yaml`:
     - Atualize `OLYMPUS_PUBLIC_URL=https://olympus.sua-empresa.com`
     - Atualize `OLYMPUS_CORS_ORIGINS=https://olympus.sua-empresa.com`
     - Atualize `CLOUD_SQL_CONNECTION_NAME=<PROJECT_ID>:<REGION>:olympus-pg`
     - Atualize as 5 imagens `newName` para `${REGION}-docker.pkg.dev/${PROJECT_ID}/olympus/<servico>` e `newTag` para `1.0.0` (a tag exata enviada no Passo 4).
     - Atualize `olympus.example.com` nos patches dos Ingress `olympus` e `olympus-backups` para `olympus.sua-empresa.com`.
2. **Crie os segredos locais (gitignored) fora do controle de versão**:

```bash
cd k8s/overlays/cloudsql   # ou k8s/overlays/prod

cp secrets.env.example secrets.env
# Gere os segredos e preencha em secrets.env:
echo "OLYMPUS_INTERNAL_KEY=$(openssl rand -hex 32)"
echo "OLYMPUS_ENCRYPTION_KEY=$(openssl rand -base64 32)"
echo "OLYMPUS_ROOT_PASSWORD=$(openssl rand -base64 24)"
# Edite secrets.env substituindo DB_USERNAME, DB_PASSWORD, OLYMPUS_INTERNAL_KEY,
# OLYMPUS_ROOT_PASSWORD e OLYMPUS_ENCRYPTION_KEY pelos valores gerados!

# Gere a chave privada RSA PKCS#8 PEM para assinatura JWT (obrigatória para >= 2 réplicas):
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private-key.pem
```

> **Alternativa recomendada para guarda aos 90 dias (GCP Secret Manager):** salve uma cópia criptografada de `secrets.env` e `jwt-private-key.pem` no **Secret Manager** (Console: **☰ → Segurança → Secret Manager → + Criar secret**) para recuperar exatamente a mesma `OLYMPUS_ENCRYPTION_KEY` e `jwt-private-key.pem` quando recriar o cluster!

3. **Pré-visualize e aplique**:

```bash
# Volte para a raiz do repo
cd ../../..

# Confira o YAML final renderizado sem aplicar:
kubectl kustomize k8s/overlays/cloudsql | less

# Aplique no cluster GKE:
kubectl apply -k k8s/overlays/cloudsql
```

*(Opcional) Se quiser ativar **backup automático noturno direto no Google Cloud Storage**, siga [`k8s/components/backup-cronjob/README.md`](../k8s/components/backup-cronjob/README.md) combinando `backup-cronjob` + `alternatives/gcs` no `kustomization.yaml`.*

---

## Passo 10 — Verificação de saúde, primeiro acesso e validação fim-a-fim

1. **Acompanhe o rollout de todos os pods e certificado TLS:**

```bash
kubectl -n olympus get pods -w
kubectl -n olympus rollout status deploy/auth-service deploy/registry-service deploy/core-service deploy/gateway deploy/frontend
kubectl -n olympus get ingress,certificate
```

Todos os pods devem atingir `1/1 Running` (ou `2/2` nos serviços com sidecar `cloud-sql-proxy`) e o `Certificate` `olympus-tls` deve ficar `READY = True`.

2. **Confirme logs saudáveis:**

```bash
kubectl -n olympus logs deploy/auth-service -c auth-service --tail=30
kubectl -n olympus logs deploy/gateway --tail=30
```

3. **Teste endpoints públicos pelo domínio HTTPS:**

```bash
# JWKS público do auth via gateway:
curl -fsS https://olympus.sua-empresa.com/api/auth/.well-known/jwks.json

# Health do gateway (em prod show-details: never -> {"status":"UP"}):
curl -fsS https://olympus.sua-empresa.com/api/actuator/health
```

4. **Primeiro acesso na interface Web:**
   - Abra `https://olympus.sua-empresa.com` no navegador.
   - Faça login com usuário **`rootuser`** e a senha definida em `OLYMPUS_ROOT_PASSWORD` no `secrets.env`.
   - Vá imediatamente em **Meu perfil** e altere a senha do `rootuser`.
   - Acesse **Administração → Configurações** (`/settings`) e verifique o card **Backup e restauração** (confirme que o status aparece disponível — isto prova que `/data/backups` tem permissão de escrita com `fsGroup: 1000`).
   - Faça um teste de upload pequeno (ex.: anexo/avatar ou novo usuário/tenant) para validar gravação em `/data/files` e no PostgreSQL.

---

## Passo 11 — Troubleshooting no GKE

| Sintoma | Causa provável no GKE | Como diagnosticar e resolver |
| --- | --- | --- |
| **`ImagePullBackOff` / `ErrImagePull`** | Nome/tag incorreta no `kustomization.yaml` ou nó GKE sem permissão no Artifact Registry (raro no mesmo projeto; comum se o AR estiver em outro projeto) | `kubectl -n olympus describe pod <pod>`. Confira URL `<REGION>-docker.pkg.dev/<PROJECT_ID>/olympus/...`. Se o AR estiver em outro projeto, conceda `roles/artifactregistry.reader` à Service Account dos nós GKE (`<PROJECT_NUMBER>-compute@developer.gserviceaccount.com`). |
| **`exec format error` (`CrashLoopBackOff`)** | Imagem compilada localmente em Mac Apple Silicon (`linux/arm64`) enviada para nós GKE `amd64` | Recompile com `docker buildx build --platform linux/amd64 --push` ou use Cloud Build / Cloud Shell. |
| **`CrashLoopBackOff` com `Refusing to start with insecure production configuration`** | `StartupGuard` / `ProdSecretsCheck` / `ProdSecretRules` detectou placeholder ou segredo faltando em `SPRING_PROFILES_ACTIVE=prod` | `kubectl -n olympus logs <pod>`. Confirme que `OLYMPUS_ROOT_PASSWORD`, `OLYMPUS_INTERNAL_KEY`, `DB_PASSWORD` não estão vazios/padrão dev e que `OLYMPUS_ENCRYPTION_KEY` tem 32 bytes em Base64 (`openssl rand -base64 32`). |
| **`InvalidPemKey` / erro ao ler `jwt-private-key.pem`** | Chave gerada com `openssl genrsa` (PKCS#1) em vez de `openssl genpkey` (PKCS#8) | Gere novamente com `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private-key.pem` e reaplique `kubectl apply -k`. |
| **PVC em `Pending` ou `Multi-Attach error` no `core-service`** | `core-service` foi escalado para `> 1` réplica ou `strategy` alterada de `Recreate` para `RollingUpdate` | `core-files` e `core-backups` são `ReadWriteOnce`. Mantenha `core-service` em `replicas: 1` e `strategy: Recreate` (não altere para >1 sem trocar storage para RWX/Filestore). |
| **Backup desabilitado (`DEGRADED`) ou `Permission denied` em `/data/files` / `/data/backups`** | `fsGroup: 1000` ausente no pod ou upload/backup rodando sem `runAsUser: 1000` | `core-service` já define `runAsUser: 1000`, `fsGroup: 1000`. Se usar storage customizado NFS/Filestore com `root_squash`, ajuste UID/permissões da exportação para `1000:1000`. No GCS CronJob verifique `defaultMode: 288` (`0440`). |
| **`502 Bad Gateway` no Ingress / Load Balancer** | 1) Usando GKE Gateway/GCE sem `NetworkPolicy` liberando probes (`35.191.0.0/16`, `130.211.0.0/22`), OU 2) GCLB batendo em `GET /` no `gateway:8080` em vez de `/actuator/health/readiness`, OU 3) `gateway` ainda subindo | Teste `kubectl -n olympus port-forward svc/gateway 8080:8080` e `curl localhost:8080/actuator/health/readiness`. Se o pod responde e o LB dá 502, revise a `NetworkPolicy` e o `HealthCheckPolicy` (GCLB) ou os logs do pod `ingress-nginx-controller`. |
| **`413 Payload Too Large` ou timeout ao restaurar backup** | Usando Ingress fora da configuração `olympus-backups` ou timeout padrão de 30 s em Load Balancer GCLB | Garanta que `/api/core/backups` vai pelo Ingress `olympus-backups` (`2048m`, `3600s`) — ou, na GKE Gateway API, crie `GCPBackendPolicy` com `timeoutSec: 3600`. |

---

## Passo 12 — Runbook: Recriar o cluster GKE a cada ~90 dias

Como o cluster Kubernetes é apagado periodicamente (~90 dias), este é o procedimento seguro para **zero perda de dados**:

```mermaid
sequenceDiagram
  autonumber
  actor Admin
  participant OldGKE as Cluster Antigo (/settings)
  participant Vault as Secret Manager / Cofre Offline
  participant Bucket as GCS / Disco Local
  participant NewGKE as Cluster Novo (GKE)
  participant SQL as Cloud SQL (se usado)

  Admin->>Vault: Conferir secrets.env, jwt-private-key.pem e senha do backup
  Admin->>OldGKE: Baixar backup completo (.zip.enc) via /settings (ou validar job no GCS)
  OldGKE-->>Bucket: Salva DBs (auth, registry, core) + /data/files + módulos com contrato
  Note over Admin,OldGKE: Apagar cluster antigo (Cloud SQL com deletion-protection permanece intacto!)
  Admin->>NewGKE: Criar novo GKE + reservar/reusar IP + DNS + Ingress/Gateway
  Admin->>NewGKE: Aplicar kustomization com OS MESMOS secrets.env e jwt-private-key.pem
  alt Usando Cloud SQL
    NewGKE->>SQL: Serviços conectam nos bancos existentes (apenas restaurar se quiser voltar /data/files ou estado antigo)
  else Usando Postgres in-cluster ou restauração completa
    Admin->>NewGKE: Login rootuser -> /settings -> Restaurar backup (.zip.enc) -> RESTAURAR BACKUP
  end
  Admin->>NewGKE: Subir módulos externos e validar login, tenants, arquivos e módulos
```

### Checklist antes de destruir o cluster antigo

1. **Garanta fora do cluster (Secret Manager ou cofre seguro):**
   - `secrets.env` completo — **crítico:** especialmente `OLYMPUS_ENCRYPTION_KEY` (sem ela senhas SMTP de tenants ficam ilegíveis).
   - `jwt-private-key.pem` (mantém a identidade de assinatura estável).
   - A **senha de criptografia** do backup `.zip.enc`.
2. **Gere e baixe um backup fresco fora do cluster:**
   - Pela UI: **Administração → Configurações** (`/settings`) → **Backup e restauração → Baixar backup**, informe uma senha forte e salve o arquivo `.zip.enc` localmente ou no bucket GCS (mesmo usando Cloud SQL, esse `.zip.enc` traz todos os arquivos de `/data/files` do PVC `core-files`!).
   - Se houver módulos **sem** contrato de backup (veja [`docs/deploy-modules-k8s.md`](deploy-modules-k8s.md)), gere o `pg_dump` deles também.
3. **Confirme que a instância Cloud SQL (se usada) tem `Proteção contra exclusão` ativada** antes de deletar o cluster GKE.

### Subir o cluster novo e restaurar

1. Crie o novo cluster GKE (Passo 5) e conecte o `kubectl` (Passo 6).
2. Reaponte o DNS para o novo IP do Ingress (ou reutilize o IP estático `olympus-ingress-ip`, que sobrevive à exclusão do cluster!).
3. Reinstale `ingress-nginx` + `cert-manager` (ou GKE Gateway API) — Passo 8.
4. Caso use `k8s/overlays/cloudsql`, reaplique a permissão Workload Identity **apenas se o namespace/SA mudar** (como o `PROJECT_ID`, o namespace `olympus` e o nome `olympus-cloudsql` são iguais, o binding existente já continua válido!).
5. Aplique o overlay do Olympus com **os mesmos `secrets.env` e `jwt-private-key.pem`**.
6. Se usou **Postgres novo/vazio** (ou precisa recuperar os uploads de `/data/files` do PVC anterior):
   - Entre como `rootuser` (senha de `OLYMPUS_ROOT_PASSWORD`), vá em **Administração → Configurações** (`/settings`), envie o `.zip.enc`, rode o **dry-run**, confirme digitando **`RESTAURAR BACKUP`** e faça login novamente com as credenciais restauradas. Veja detalhes completos em [`docs/backup-restore.md`](backup-restore.md).
7. Reimplante os módulos externos (os registros de módulos já terão voltado no `olympus_registry`; se o módulo usa `StatefulSet` próprio em cluster, restaure o backup/dump do módulo também).
