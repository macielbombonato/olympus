# Banco de dados no Google Cloud Platform (GCP)

Guia comparativo e passo a passo para configurar o PostgreSQL do Olympus no GCP: **PostgreSQL dentro do cluster GKE** (`k8s/components/postgres`) versus **Cloud SQL for PostgreSQL** (via **IP Privado** ou **Cloud SQL Auth Proxy + Workload Identity**), levando em conta que o cluster Kubernetes é recriado a cada ~90 dias.

---

## Visão geral e impacto do ciclo de 90 dias

```mermaid
flowchart TB
  subgraph C90["Cluster GKE (destruído a cada ~90 dias)"]
    APP["auth / registry / core"]
    CORE_PVC[("PVCs core-files + core-backups<br/>(apagados com o cluster!)")]
    IN_PG[("Opção A: Postgres in-cluster<br/>(apagado com o cluster!)")]
  end

  subgraph PERSIST["Recursos fora do cluster (sobrevivem aos 90 dias)"]
    CSQL[("Opção B: Cloud SQL PostgreSQL<br/>olympus_auth · olympus_registry · olympus_core")]
    GCS[("Google Cloud Storage<br/>Backups .zip.enc (DBs + /data/files)")]
  end

  APP -->|"Opção A"| IN_PG
  APP -->|"Opção B"| CSQL
  APP --> CORE_PVC
  CORE_PVC -. "UI /settings ou backup-cronjob" .-> GCS
```

---

## Comparação das opções no GCP

| Critério | Postgres in-cluster (`k8s/components/postgres`) | Cloud SQL — IP Privado (`k8s/overlays/prod`) | Cloud SQL — Auth Proxy + Workload Identity (`k8s/overlays/cloudsql`) |
| --- | --- | --- | --- |
| **Sobrevive à recriação do GKE aos 90 dias?** | **Não** — o PVC (`standard-rwo`, `ReclaimPolicy: Delete`) é destruído com o cluster | **Sim** — instância gerenciada fica fora do cluster | **Sim** — instância gerenciada fica fora do cluster |
| **Backups automáticos + PITR** | Apenas o backup lógico da UI (`/settings`) ou `backup-cronjob` | Diários gerenciados pelo GCP + UI (`/settings`) | Diários gerenciados pelo GCP + UI (`/settings`) |
| **Segurança de conexão** | `NetworkPolicy` interna no namespace | VPC privada + `sslmode=require` | Túnel **IAM + mTLS automático** sem abrir firewall ou gerenciar cert SSL do DB |
| **Requisitos extras no GCP** | Nenhum | VPC Peering (`Private Services Access`) | **Workload Identity** habilitado no GKE (padrão no Autopilot) + Service Account GCP |
| **Consumo no cluster GKE** | ~256–512 Mi RAM + PVC 5 Gi | Zero no cluster | ~64 Mi RAM / pod sidecar (`auth`, `registry`, `core`) |
| **Custo mensal aproximado (estimativa)** | **~US$ 2–5** (só disco PD 5 Gi; usa CPU/RAM dos nós já pagos) | **~US$ 10–35** (`db-f1-micro` / `db-g1-small` dev/homolog) ou **~US$ 90–140+** (`db-custom-2-4096` prod zonal; ~2× com HA regional) | Mesmo custo do Cloud SQL + consumo mínimo de CPU/RAM do sidecar no GKE |
| **Quando escolher** | Laboratórios, dev, PoCs descartáveis | Produção quando já existe VPC Peering configurada e quer latência mínima | **Produção no GKE com menor atrito de rede/firewall e troca simples de cluster a cada 90 dias** |

> **Observação sobre valores:** as faixas de custo acima são estimativas referenciais para a região `southamerica-east1` (São Paulo) ou `us-central1` sem descontos de CUD; confirme sempre na [Calculadora de Preços do Google Cloud](https://cloud.google.com/products/calculator) antes de provisionar produção.

### Recomendação justificada

1. **Para produção / ambiente contínuo (recriação de cluster a cada ~90 dias): use Cloud SQL for PostgreSQL** com o overlay [`k8s/overlays/cloudsql`](../k8s/overlays/cloudsql/README.md) (Auth Proxy + Workload Identity) — ou [`k8s/overlays/prod`](../k8s/overlays/prod/kustomization.yaml) se preferir IP Privado direto.
   - **Por quê:** os três bancos da plataforma (`olympus_auth`, `olympus_registry`, `olympus_core`) permanecem intactos quando você apaga o cluster GKE e cria o novo.
   - **Importante sobre `/data/files`:** o Cloud SQL guarda os **bancos de dados**, mas arquivos enviados ao `core-service` vivem no PVC `core-files` (`/data/files`). Por isso, **continue exportando o backup completo pela tela `/settings` (ou via `backup-cronjob` para o Cloud Storage)** antes de apagar o cluster, e faça o restore no cluster novo quando precisar recuperar tanto bancos quanto uploads.
2. **Para testes rápidos ou ambiente efêmero de desenvolvimento:** use o **Postgres in-cluster** (`k8s/overlays/dev` ou habilitando `components/postgres`), lembrando que apagar o cluster apaga tudo que não foi baixado em `.zip`/`.zip.enc`.

---

## Opção A: Postgres dentro do cluster (`k8s/components/postgres`)

O componente [`k8s/components/postgres/postgres.yaml`](../k8s/components/postgres/postgres.yaml) já está pronto para GKE:

- `StatefulSet` `postgres` com imagem `postgres:17-alpine`, UID/GID/fsGroup `70`, `fsGroupChangePolicy: OnRootMismatch` e `PGDATA=/var/lib/postgresql/data/pgdata` (evita conflito com `lost+found` de discos GCE ext4).
- `PersistentVolumeClaim` `ReadWriteOnce` de `5Gi` usando a StorageClass padrão do GKE (`standard-rwo`).
- Script de inicialização (`init-databases.sh`) cria automaticamente `olympus_auth`, `olympus_registry` e `olympus_core` no primeiro boot.
- `NetworkPolicy` `allow-postgres-from-services` libera a porta `5432` exclusivamente para `auth-service`, `registry-service` e `core-service`.

Para ativá-lo, basta usar `k8s/overlays/dev` (já inclui o componente) ou adicioná-lo em `components:` de um overlay customizado garantindo que `POSTGRES_PASSWORD` seja idêntica a `DB_PASSWORD` no `secrets.env`.

---

## Opção B: Cloud SQL for PostgreSQL (Passo a passo no Console + `gcloud`)

### B.1 — Criar a instância Cloud SQL (Console GCP clique a clique)

1. No [Console do Google Cloud](https://console.cloud.google.com/), selecione seu **Projeto** no topo.
2. Abra o menu lateral (**☰**) → **Armazenamento** (*Storage*) → **SQL** (se solicitado, clique em **Ativar API**).
3. Clique em **Criar instância** (*Create instance*) → escolha **PostgreSQL**.
4. Preencha os campos principais:
   - **ID da instância** (*Instance ID*): `olympus-pg`
   - **Senha** (do usuário padrão `postgres`): defina uma senha forte e guarde em local seguro.
   - **Versão do banco de dados**: `PostgreSQL 17`
   - **Edição do Cloud SQL**: escolha **Enterprise** (suficiente e bem mais econômica que Enterprise Plus).
   - **Predefinição (Preset)**:
     - **Sandbox / Dev**: `1 vCPU, 3,75 GB` (`db-f1-micro` ou `db-g1-small` para testes leves).
     - **Produção**: `2 vCPU, 8 GB` (ou `2 vCPU, 4 GB`) + disponibilidade **Zonal** (ou **Várias zonas / HA** se precisar de failover automático).
5. Em **Região**, escolha a **mesma região** do seu cluster GKE (ex.: `southamerica-east1` — São Paulo — ou `us-central1`) para evitar latência e cobrança de tráfego entre regiões.
6. Expanda **Personalizar sua instância** (*Customize your instance*) → **Conexões** (*Connections*):
   - **Para usar com `k8s/overlays/cloudsql` (Auth Proxy + Workload Identity):** você pode manter **IP público** habilitado **sem nenhuma rede autorizada** (ninguém na internet consegue conectar diretamente porque não há IP liberado; só o proxy autenticado via IAM conecta) **OU** habilitar também **IP privado**.
   - **Para usar apenas IP Privado (`k8s/overlays/prod` sem proxy ou proxy com `--private-ip`):** marque **IP privado**, selecione a rede `default` (ou sua VPC) e, se solicitado, clique em **Configurar conexão** (*Set up connection*) para ativar a API *Service Networking* e alocar automaticamente um intervalo de IPs.
7. Em **Proteção de dados** (*Data protection*): mantenha **Backups automáticos** ligados (ex.: retenção de 7–30 dias) e marque **Proteção contra exclusão** (*Deletion protection*) para impedir que a instância seja apagada por engano quando você deletar o cluster GKE aos 90 dias.
8. Clique em **Criar instância** e aguarde ~5 minutos até aparecer o ícone verde.

<details>
<summary>Equivalente via CLI (<code>gcloud</code>)</summary>

```bash
export PROJECT_ID="seu-projeto-gcp"
export REGION="southamerica-east1"

gcloud services enable sqladmin.googleapis.com servicenetworking.googleapis.com --project="$PROJECT_ID"

# Instância Zonal PostgreSQL 17 (ajuste --tier conforme sua carga: db-g1-small, db-custom-2-4096, etc.)
gcloud sql instances create olympus-pg \
  --project="$PROJECT_ID" \
  --database-version=POSTGRES_17 \
  --edition=enterprise \
  --tier=db-custom-2-4096 \
  --region="$REGION" \
  --storage-type=SSD \
  --storage-size=20GB \
  --storage-auto-increase \
  --backup-start-time=03:00 \
  --deletion-protection
```

</details>

---

### B.2 — Criar bancos e usuário da plataforma

Cada serviço exige um banco isolado (ADR 0006). Crie **exatamente** estes nomes:

1. No menu lateral da instância `olympus-pg`, clique em **Bancos de dados** (*Databases*) → **Criar banco de dados**:
   - `olympus_auth`
   - `olympus_registry`
   - `olympus_core`
   - *(Opcional, se for usar Cloud SQL também para módulos)* um banco exclusivo por módulo, ex.: `vm` (para o Vibe Manager) ou `billing`.
2. Agora clique em **Usuários** (*Users*) → **Adicionar conta de usuário** (*Add user account*):
   - Tipo **Autenticação integrada**: usuário `olympus` com senha forte (a mesma que irá em `DB_USERNAME=olympus` e `DB_PASSWORD=...` em `secrets.env`).
   - *(Para módulos em produção no Cloud SQL)* crie um usuário dedicado para cada módulo (ex.: `vm_user`) e dê privilégios apenas no banco do módulo (`vm`), evitando que um módulo enxergue `olympus_*` (o `PlatformDatabaseGuard` do SDK também bloqueia o boot se apontar para `olympus_*`).

<details>
<summary>Equivalente via CLI (<code>gcloud</code>)</summary>

```bash
for db in olympus_auth olympus_registry olympus_core; do
  gcloud sql databases create "$db" --instance=olympus-pg --project="$PROJECT_ID"
done

# Troque pela mesma senha que colocará no secrets.env
gcloud sql users create olympus \
  --instance=olympus-pg \
  --password="TROQUE_POR_SENHA_FORTE" \
  --project="$PROJECT_ID"
```

</details>

---

### B.3 — Modo 1 (Recomendado): Cloud SQL Auth Proxy + Workload Identity (`k8s/overlays/cloudsql`)

Este repositório traz o overlay pronto [`k8s/overlays/cloudsql/`](../k8s/overlays/cloudsql/README.md), que injeta o **Cloud SQL Auth Proxy v2** como sidecar nativo nos pods de `auth-service`, `registry-service` e `core-service`. Os containers Java se conectam localmente em `jdbc:postgresql://127.0.0.1:5432/olympus_<svc>` usando `DB_USERNAME` e `DB_PASSWORD`, enquanto o proxy estabelece túnel criptografado mTLS com IAM do GCP.

> **Por que manter `DB_PASSWORD` com o Auth Proxy?** Os serviços `auth-service`, `registry-service` e `core-service` verificam na subida em perfil `prod` (`StartupGuard` / `ProdSecretRules`) que `DB_PASSWORD` não esteja vazia nem igual ao padrão de dev (`olympus`). Portanto, a autenticação do **túnel** é via Workload Identity (IAM), e a autenticação no **Postgres** usa `DB_USERNAME` + `DB_PASSWORD` vindos do Secret `olympus-secrets`.

#### Passo a passo no Console (clique a clique)

1. **Anote o Nome da conexão** (*Connection name*): na página **Visão geral** da instância `olympus-pg`, copie o valor no formato `PROJECT_ID:REGION:olympus-pg`.
2. **Crie a Service Account do GCP (IAM)**:
   - Menu **☰ → IAM e administrador → Contas de serviço** (*Service Accounts*) → **+ Criar conta de serviço**.
   - **Nome**: `olympus-cloudsql` → **Criar e continuar**.
   - Em **Papel** (*Role*), selecione **Cliente do Cloud SQL** (`roles/cloudsql.client`) → **Continuar** → **Concluir**.
3. **Vincule a conta GCP à conta do Kubernetes (Workload Identity)**:
   - Como esse vínculo usa uma principal especial (`serviceAccount:PROJECT_ID.svc.id.goog[olympus/olympus-cloudsql]`), o caminho mais direto é pelo **Cloud Shell** (ícone `>_` no canto superior direito do Console):

```bash
export PROJECT_ID="seu-projeto-gcp"

gcloud iam service-accounts add-iam-policy-binding \
  "olympus-cloudsql@${PROJECT_ID}.iam.gserviceaccount.com" \
  --project="$PROJECT_ID" \
  --role="roles/iam.workloadIdentityUser" \
  --member="serviceAccount:${PROJECT_ID}.svc.id.goog[olympus/olympus-cloudsql]"
```

4. **Ajuste o overlay `k8s/overlays/cloudsql/`**:
   - Em [`k8s/overlays/cloudsql/serviceaccount.yaml`](../k8s/overlays/cloudsql/serviceaccount.yaml): substitua `PROJECT_ID` em `iam.gke.io/gcp-service-account`.
   - Em [`k8s/overlays/cloudsql/kustomization.yaml`](../k8s/overlays/cloudsql/kustomization.yaml): atualize `CLOUD_SQL_CONNECTION_NAME` (`PROJECT_ID:REGION:olympus-pg`), as imagens do Artifact Registry e o domínio público.
   - Em [`k8s/overlays/cloudsql/cloudsql-proxy.yaml`](../k8s/overlays/cloudsql/cloudsql-proxy.yaml): **se** sua instância Cloud SQL tiver **somente IP privado** (sem IP público), descomente `- "--private-ip"` nos três `initContainers`.
5. Preencha `secrets.env` + `jwt-private-key.pem` e aplique: `kubectl apply -k k8s/overlays/cloudsql`.

---

### B.4 — Modo 2: IP Privado direto (`k8s/overlays/prod`)

Se preferir conectar os serviços Java diretamente ao IP interno do Cloud SQL na VPC (sem sidecar):

1. Garanta que o cluster GKE é **VPC-native** (padrão em clusters novos) e está na mesma VPC onde o **IP privado** do Cloud SQL foi alocado.
2. Na instância Cloud SQL → **Conexões → Segurança**, habilite **Somente SSL** (*Allow only SSL connections* / `ENCRYPTED_ONLY`), mantendo modo que não exija certificado de cliente (`TRUSTED_CLIENT_CERTIFICATE_NOT_REQUIRED`), pois `db-urls.yaml` usa `?sslmode=require`.
3. Copie o **Endereço IP privado** da visão geral da instância (ex.: `10.42.0.3`).
4. Substitua `<managed-host>` em [`k8s/overlays/prod/db-urls.yaml`](../k8s/overlays/prod/db-urls.yaml) por esse IP privado:
   - `jdbc:postgresql://10.42.0.3:5432/olympus_auth?sslmode=require`
   - `jdbc:postgresql://10.42.0.3:5432/olympus_registry?sslmode=require`
   - `jdbc:postgresql://10.42.0.3:5432/olympus_core?sslmode=require`
5. Aplique `kubectl apply -k k8s/overlays/prod`.

---

### B.5 — Como validar a conexão e as migrations Flyway

```bash
# 1. Veja se o sidecar cloud-sql-proxy iniciou (no overlay cloudsql) e se os serviços ficaram Ready
kubectl -n olympus get pods -w

# 2. Confira os logs de subida (Flyway + saúde)
kubectl -n olympus logs deploy/auth-service -c auth-service | grep -E "Flyway|Started AuthServiceApplication"
kubectl -n olympus logs deploy/registry-service -c registry-service | grep -E "Flyway|Started RegistryApplication"
kubectl -n olympus logs deploy/core-service -c core-service | grep -E "Flyway|Started CoreServiceApplication"
```

Se usar `k8s/overlays/cloudsql` e o proxy falhar ao autenticar no GCP, inspecione o container sidecar diretamente:

```bash
kubectl -n olympus logs deploy/auth-service -c cloud-sql-proxy
```

Erros comuns:
- `google: could not find default credentials` / `IAM` → verifique se o cluster tem Workload Identity ativado, se `iam.gke.io/gcp-service-account` no `ServiceAccount/olympus-cloudsql` está correto e se a role `roles/iam.workloadIdentityUser` foi vinculada ao namespace `olympus`.
- `password authentication failed for user` → `DB_USERNAME` ou `DB_PASSWORD` no Secret `olympus-secrets` não batem com o usuário criado no Cloud SQL.
- `database "olympus_auth" does not exist` → crie os bancos `olympus_auth`, `olympus_registry` e `olympus_core` manualmente no Cloud SQL antes de subir os serviços (o Spring/Flyway não cria o *database*, apenas as tabelas).
