# Relatório de Prontidão para Google Kubernetes Engine (GKE)

Auditoria técnica dos manifestos Kubernetes (`k8s/`), template de módulos (`templates/module/k8s/`), Dockerfiles, `docker-compose.yml`, configurações Spring Boot (`application*.yml`) e configuração Nginx (`frontend/nginx/`) com foco em execução em produção no **Google Kubernetes Engine (GKE)** — incluindo o requisito de recriação periódica do cluster a cada ~90 dias.

> **Veredito geral:** **Pronto com ressalvas** — a base de segurança, isolamento de rede, probes, separação de bancos e fluxo de backup/restauração é sólida e aderente a Kubernetes endurecido; antes do primeiro deploy real em GKE é necessário aplicar/decidir **2 pendências de ambiente** (Ingress controller vs GKE Gateway API; preenchimento de Registry/domínio/banco/segredos) e observar **as ressalvas de Autopilot, Dataplane V2 e persistência aos 90 dias**. Os 4 defeitos claros encontrados nos manifestos e scripts já foram corrigidos nesta auditoria.

---

## Mapa de arquitetura alvo no GKE

```mermaid
flowchart LR
  U([Usuário / Navegador]) --> LB["HTTPS Ingress / GKE Gateway<br/>(IP Estático + TLS)"]
  LB -- "/" --> FE["frontend :80<br/>(nginx-unprivileged uid 101 :8080)"]
  LB -- "/api/**" --> GW["gateway :8080<br/>(Spring Cloud Gateway)"]
  LB -- "/api/core/backups<br/>(2 GB / 3600s)" --> GW

  GW --> AUTH["auth-service :8081"]
  GW --> REG["registry-service :8082"]
  GW --> CORE["core-service :8083"]
  GW -. "/api/modules/&lt;prefix&gt;/**" .-> MOD["&lt;key&gt;-module :809x<br/>(ClusterIP interno)"]

  AUTH & REG & CORE --> DB[("Cloud SQL PostgreSQL<br/>(sobrevive aos 90 dias)<br/>via Private IP ou Auth Proxy")]
  MOD --> MDB[("Banco exclusivo do módulo<br/>(StatefulSet PVC ou DB no Cloud SQL)")]
  CORE --> PVC[("PVCs standard-rwo<br/>core-files 10Gi · core-backups 20Gi")]
  CJ["CronJob olympus-backup"] -- "POST /internal/backups" --> CORE
  CJ --> GCS[("Google Cloud Storage<br/>(.zip.enc fora do cluster)")]
```

---

## Classificação completa dos achados

### BLOQUEANTE

| ID | Área | Achado | Evidência | Estado / Ação |
| --- | --- | --- | --- | --- |
| **B1** | Ingress & NetworkPolicy | A base usa exclusivamente `ingressClassName: nginx` + anotações `nginx.ingress.kubernetes.io/*` + `cert-manager.io/cluster-issuer` e `NetworkPolicy` restrita ao namespace `ingress-nginx`. Um cluster GKE novo **não** traz `ingress-nginx` nem `cert-manager`. Se tentar usar Ingress GCE clássico ou GKE Gateway API sem adaptar a `NetworkPolicy`, os health checks do GCLB (`35.191.0.0/16`, `130.211.0.0/22`) são bloqueados por `default-deny-ingress` → **502 Bad Gateway**; além disso, o Ingress GCE clássico não mescla os objetos `olympus` e `olympus-backups`. | `k8s/base/ingress.yaml`, `k8s/base/ingress-backups.yaml`, `k8s/base/networkpolicy.yaml`, `k8s/overlays/prod/kustomization.yaml` | **Pendente de decisão** ([`docs/deploy-gke.md`](deploy-gke.md) detalha Opção A: instalar `ingress-nginx` + `cert-manager`, e Opção B: GKE Gateway API nativa) |
| **B2** | Placeholders de produção | `k8s/overlays/prod` e `k8s/overlays/cloudsql` trazem propositalmente valores fictícios (`registry.example.com`, `olympus.example.com`, `<managed-host>` ou `PROJECT_ID:REGION:olympus-pg`) e não possuem `secrets.env` nem `jwt-private-key.pem` versionados. Em `SPRING_PROFILES_ACTIVE=prod`, `StartupGuard`, `ProdSecretsCheck` e `ProdSecretRules` abortam o boot se faltarem segredos reais ou se `OLYMPUS_ENCRYPTION_KEY` não tiver 32 bytes em Base64. | `k8s/overlays/prod/kustomization.yaml`, `k8s/overlays/prod/db-urls.yaml`, `StartupGuard.java`, `ProdSecretsCheck.java`, `ProdSecretRules.java` | **Pendente por ambiente** (preencher no momento do deploy seguindo [`docs/deploy-gke.md`](deploy-gke.md) e [`docs/environment-variables.md`](environment-variables.md)) |
| **B3** | Backup CronJob GCS | O patch de GCS montava o Secret `olympus-backup-gcs` com `defaultMode: 256` (`0400` octal) enquanto o pod executa com `runAsUser: 1000` e `fsGroup: 1000`. Em Kubernetes, arquivos de `Secret` têm dono `uid=0` (`root`) e grupo `fsGroup` (`1000`); modo `0400` nega leitura ao grupo e causa `Permission denied` em `gcloud auth activate-service-account --key-file=/var/run/gcs/key.json`. | `k8s/components/backup-cronjob/alternatives/gcs/patch.yaml` | **CORRIGIDO** para `defaultMode: 288` (`0440` octal) |
| **B4** | Recursos vs GKE Autopilot | `frontend` (`limits.memory: 128Mi`) e o banco do template de módulo (`templates/module/k8s/db.yaml`, `limits.memory: 384Mi`) ficam abaixo do piso padrão do **GKE Autopilot** (`512Mi` por pod na classe general-purpose). O webhook do Autopilot rejeita pods quando precisa elevar `requests.memory` acima de `limits.memory`. | `k8s/base/frontend.yaml`, `k8s/overlays/prod/resources.yaml`, `templates/module/k8s/db.yaml` | **Bloqueante apenas se escolher Autopilot** (no **GKE Standard**, recomendado, funciona como está; veja comparação em [`docs/deploy-gke.md`](deploy-gke.md)) |

### ATENÇÃO

| ID | Área | Achado | Evidência | Estado / Ação |
| --- | --- | --- | --- | --- |
| **A1** | JVM / OOM em K8s | Os manifestos `k8s/base/{auth,registry,core,gateway}.yaml` e `templates/module/k8s/module.yaml` sobrescreviam `JAVA_TOOL_OPTIONS` com `"-XX:MaxRAMPercentage=75"`, removendo `-XX:+ExitOnOutOfMemoryError` definido nos Dockerfiles. Em `OutOfMemoryError`, a JVM podia permanecer degradada sem reiniciar o pod. | `k8s/base/{auth,registry,core,gateway}.yaml`, `templates/module/k8s/module.yaml`, `docker/service.Dockerfile` | **CORRIGIDO** — `-XX:+ExitOnOutOfMemoryError` restaurado em todos |
| **A2** | Banco de módulo & template K8s | `templates/module/k8s/db.yaml` não possuía `startupProbe` (risco de `livenessProbe` matar `initdb` lento em Persistent Disk frio) nem `fsGroupChangePolicy: OnRootMismatch` (assim como `k8s/components/postgres/postgres.yaml`). Também faltava `templates/module/k8s/db-secrets.env.example` mencionado no `README.md` do template, e `scripts/new-module.sh` só aplicava substituições em `.env.example` (não em `*.env.example`). | `templates/module/k8s/db.yaml`, `k8s/components/postgres/postgres.yaml`, `templates/module/k8s/kustomization.yaml`, `scripts/new-module.sh` | **CORRIGIDO** — `startupProbe`, `fsGroupChangePolicy: OnRootMismatch`, `db-secrets.env.example` e padrão `*.env.example` no gerador |
| **A3** | Probes no `auth-service` | `auth-service/src/main/resources/application.yml` habilitava `management.endpoint.health.probes.enabled: true`, mas omitia `management.health.livenessstate.enabled` e `readinessstate.enabled` declarados nos outros 3 serviços e no template. | `services/auth-service/src/main/resources/application.yml` | **CORRIGIDO** — flags adicionadas explicitamente |
| **A4** | Dataplane V2 & Namespaces | Sem **Dataplane V2** (ou Calico) no GKE Standard, as `NetworkPolicy` são ignoradas silenciosamente. Além disso, se um módulo subir em namespace separado do `olympus`, as `NetworkPolicy` sem `namespaceSelector` bloqueiam `gateway` e `registry`. | `k8s/base/networkpolicy.yaml`, `templates/module/k8s/module.yaml` | **Atenção operacional** — habilitar `--enable-dataplane-v2` e implantar módulos no mesmo namespace (ou usar regra cross-namespace em [`docs/deploy-modules-k8s.md`](deploy-modules-k8s.md)) |
| **A5** | Persistência RWO & ciclo de 90 dias | `core-service` usa PVCs `ReadWriteOnce` (`core-files` 10Gi e `core-backups` 20Gi) com `strategy: Recreate` e `replicas: 1`. Não pode escalar `core-service` para `> 1` réplica sem RWX (Filestore) ou GCS, e o `StorageClass` padrão `standard-rwo` usa `ReclaimPolicy: Delete` (dados somem ao apagar o cluster aos 90 dias). O mesmo vale para Postgres in-cluster. | `k8s/base/core-service.yaml`, `k8s/components/postgres/postgres.yaml` | **Mitigado com Cloud SQL + Backup** — criado overlay opcional `k8s/overlays/cloudsql/` e runbook de 90 dias em [`docs/database-gcp.md`](database-gcp.md) |
| **A6** | Arquitetura `arm64` vs `amd64` | Builds Docker executados localmente em Mac Apple Silicon geram imagens `linux/arm64` por padrão, causando `exec format error` nos nós `amd64` padrão do GKE. | Ambiente de build local vs nós GKE | **Atenção operacional** — usar `--platform linux/amd64` no `buildx` ou compilar no Cloud Shell / Cloud Build / GitHub Actions |
| **A7** | Imagens públicas & cluster privado | `backup-cronjob` (`curlimages/curl:8.11.1`, `amazon/aws-cli:2.22.35`, `google-cloud-cli:513.0.0-alpine`), `postgres:17-alpine` e `nginx-unprivileged` vêm de registries externos. Clusters GKE privados sem Cloud NAT falham no pull ou sofrem rate limit do Docker Hub. | `k8s/components/backup-cronjob/cronjob.yaml`, `alternatives/gcs/patch.yaml` | **Atenção operacional** — habilitar Cloud NAT ou espelhar imagens no Artifact Registry |
| **A8** | Overlay `dev` placeholder & tag Postgres | `k8s/overlays/dev/secrets.env.example` traz `OLYMPUS_ENCRYPTION_KEY=change-me-base64-32-bytes` (inválido se não for substituído por Base64 de 32 bytes); `k8s/components/postgres/postgres.yaml` usa tag móvel `postgres:17-alpine` (enquanto `templates/module/k8s/db.yaml` fixa `17.12-alpine`). | `k8s/overlays/dev/secrets.env.example`, `k8s/components/postgres/postgres.yaml` | **Documentado** — gerar chave real com `openssl rand -base64 32` |

### OK (verificados e em conformidade)

| Área | O que foi validado | Referência |
| --- | --- | --- |
| **SecurityContext & rootless** | Todos os pods usam `runAsNonRoot: true`, `allowPrivilegeEscalation: false`, `capabilities.drop: ["ALL"]`, `seccompProfile: RuntimeDefault`, `readOnlyRootFilesystem: true` com `emptyDir` apenas onde necessário (`/tmp`, `/var/cache/nginx`, `/etc/nginx/conf.d`, `/run/postgresql`), `automountServiceAccountToken: false`, UIDs coerentes (`1000` JVM, `101` nginx, `70` Postgres Alpine, `65532` Cloud SQL Proxy). | `k8s/base/*.yaml`, `docker/service.Dockerfile`, `frontend/Dockerfile` |
| **Portas e Probes** | Portas idênticas em toda a cadeia (`frontend` Service `80 -> pod 8080`, `gateway` `8080`, `auth` `8081`, `registry` `8082`, `core` `8083`, `postgres` `5432`). `startupProbe` / `livenessProbe` / `readinessProbe` batem com `/actuator/health/liveness`, `/actuator/health/readiness` e `/healthz`. `backupStorage`HealthIndicator retorna `DEGRADED` HTTP `200` sem derrubar `readiness` do `core-service`. | `k8s/base/*.yaml`, `core-service/application.yml`, `frontend/nginx/default.conf.template` |
| **GCE PD `lost+found`** | `PGDATA=/var/lib/postgresql/data/pgdata` evita que `initdb` falhe por causa do diretório `lost+found` na raiz de volumes ext4 do GCE Persistent Disk. | `k8s/components/postgres/postgres.yaml`, `templates/module/k8s/db.yaml` |
| **Chaves JWT em múltiplas réplicas** | `prod` e `cloudsql` injetam `OLYMPUS_JWT_PRIVATE_KEY` via `jwt-private-key.pem` (PKCS#8), garantindo que todas as réplicas do `auth-service` assinem com a mesma chave desde o primeiro boot. | `k8s/overlays/prod/kustomization.yaml`, `PemKeys.java`, `SigningKeyProvider.java` |
| **CORS, TLS & Headers** | `gateway` usa `forward-headers-strategy: framework` e `auth` usa `server.forward-headers-strategy: native` e obtém o IP do cliente pelo Tomcat, que só confia no `X-Forwarded-For` de proxies internos (`ClientAddress`); `SPRING_PROFILES_ACTIVE=prod` habilita `hsts-enabled: true` e desativa `show-details` no `/actuator/health`. | `services/gateway/src/main/resources/application*.yml`, `ClientAddress.java` |
| **Roteamento dinâmico de módulos** | Módulos são alcançados por DNS interno do cluster (`http://<svc>:<port>` ou FQDN `.svc.cluster.local`), aceito por `ModuleValidator`; `RegistryRoutesPoller` atualiza a cada `10s` (`OLYMPUS_ROUTES_REFRESH`) sem impedir subida de nenhum serviço se um módulo estiver fora. | `ModuleValidator.java`, `RegistryRoutesPoller.java`, `templates/module/k8s/` |
| **Upload/Download de backups (2 GB)** | Ingress dedicado `olympus-backups` separa `/api/core/backups` (`proxy-body-size: 2048m`, timeout `3600s`, buffering desligado) da API geral (`12m`), alinhado com `nginx` (`client_max_body_size 2048m`) e `core-service` (`max-upload-size: 2GB`, streaming direto em disco). | `k8s/base/ingress-backups.yaml`, `frontend/nginx/default.conf.template`, `BackupService.java` |
| **HPA & PDB** | HPAs definidos para `gateway`, `auth-service`, `registry-service` e `frontend` (`maxReplicas: 5`, CPU `70%`; `prod` ajusta `minReplicas: 2`); PDBs garantem `minAvailable: 1` em produção; `core-service` intencionalmente fora do HPA por causa do PVC `ReadWriteOnce`. | `k8s/base/hpa.yaml`, `k8s/base/pdb.yaml`, `k8s/overlays/prod/kustomization.yaml` |

---

## Alterações aplicadas no repositório durante a auditoria

| Arquivo alterado / criado | Motivo |
| --- | --- |
| [`k8s/components/backup-cronjob/alternatives/gcs/patch.yaml`](../k8s/components/backup-cronjob/alternatives/gcs/patch.yaml) | Corrige `defaultMode` do Secret `olympus-backup-gcs` de `256` (`0400`) para `288` (`0440`) para permitir leitura pelo `fsGroup: 1000`. |
| [`k8s/base/auth-service.yaml`](../k8s/base/auth-service.yaml), [`registry-service.yaml`](../k8s/base/registry-service.yaml), [`core-service.yaml`](../k8s/base/core-service.yaml), [`gateway.yaml`](../k8s/base/gateway.yaml) | Restaura `-XX:+ExitOnOutOfMemoryError` em `JAVA_TOOL_OPTIONS`. |
| [`k8s/components/postgres/postgres.yaml`](../k8s/components/postgres/postgres.yaml) | Adiciona `fsGroupChangePolicy: OnRootMismatch` para evitar `chown` recursivo em PVs maiores. |
| [`services/auth-service/src/main/resources/application.yml`](../services/auth-service/src/main/resources/application.yml) | Declara explicitamente `livenessstate.enabled: true` e `readinessstate.enabled: true` (padronização com os demais serviços). |
| [`templates/module/k8s/module.yaml`](../templates/module/k8s/module.yaml) | Restaura `-XX:+ExitOnOutOfMemoryError` em `JAVA_TOOL_OPTIONS`. |
| [`templates/module/k8s/db.yaml`](../templates/module/k8s/db.yaml) | Adiciona `startupProbe` e `fsGroupChangePolicy: OnRootMismatch`. |
| [`templates/module/k8s/db-secrets.env.example`](../templates/module/k8s/db-secrets.env.example) | Cria o modelo git-seguro citado pelo `README` do template. |
| [`scripts/new-module.sh`](../scripts/new-module.sh) | Passa a processar `*.env.example` (cobrindo `k8s/db-secrets.env.example` além de `.env.example`). |
| [`.gitignore`](../.gitignore) | Garante proteção também para `templates/module/k8s/db-secrets.env`. |
| [`k8s/overlays/cloudsql/`](../k8s/overlays/cloudsql/README.md) | Novo overlay **opcional** pronto para GKE + Cloud SQL Auth Proxy v2 (sidecar nativo + Workload Identity). |

---

## Validações executadas e restrições do ambiente

| Verificação | Resultado | Observação / Comando manual |
| --- | --- | --- |
| `kubectl kustomize` em `k8s/overlays/dev`, `prod`, `cloudsql` e `templates/module/k8s` (com stubs temporários) | **PASSOU** | Renderizou `dev` (26 objetos), `prod` (26 objetos), `cloudsql` (27 objetos, reescrevendo `ConfigMap` no `initContainer`) e `module-template` (7 objetos) sem erros. |
| Teste de geração `./scripts/new-module.sh` + `kubectl kustomize` no módulo gerado | **PASSOU** | Gerou módulo temporário em `/tmp`, substituiu placeholders em `k8s/db-secrets.env.example` e renderizou o Kustomize com sucesso. |
| Parse YAML estrito (Ruby `YAML.load_stream`) em todos os renderizados e `auth-service/application.yml` | **PASSOU** | Todos os manifestos e YAMLs válidos. |
| Sintaxe shell (`bash -n`) em `scripts/*.sh` e `init-databases.sh` | **PASSOU** | Sem erros de sintaxe. |
| Docker / Trivy (`quality/security/scan-iac.sh`) / `kube-linter` (`quality/security/scan-kube-linter.sh`) | **blocked by CrowdStrike (ignored by user decision)** | Docker e Trivy são bloqueados pelo EDR no sandbox. Rode manualmente fora do sandbox: `quality/security/scan-iac.sh` e `quality/security/scan-kube-linter.sh` (ou `IAC_SKIP_TRIVY=1 quality/security/build-time.sh`). |
| `kubectl apply --dry-run=client` / Maven tests / cluster GKE real | **Não executado** | Sem kubeconfig/API server GCP ativo e sem cache Maven offline no sandbox. Valide com `mvn verify` localmente e `kubectl apply --dry-run=server -k <overlay>` conectado ao GKE. |

---

## Pendências e decisões que dependem do usuário

1. **Estratégia de entrada (Ingress):** usar **Opção A** (`ingress-nginx` + `cert-manager` instalados no GKE, compatível direto com `k8s/overlays/prod` e `cloudsql`) ou **Opção B** (**GKE Gateway API** nativa + Certificate Manager, exigindo os manifestos de `Gateway`/`HTTPRoute`/`GCPBackendPolicy` e ajuste na `NetworkPolicy` descritos em [`docs/deploy-gke.md`](deploy-gke.md))?
2. **Modo GKE:** **GKE Standard** (recomendado — compatível imediato com os manifests) ou **GKE Autopilot** (requer elevar `memory` do `frontend` e de `db.yaml` dos módulos para ≥ `512Mi`)?
3. **Banco de dados no GCP:** **Cloud SQL via Auth Proxy** (`k8s/overlays/cloudsql`, recomendado por segurança e sobreviver à recriação do cluster aos 90 dias), **Cloud SQL via IP Privado** (`k8s/overlays/prod` + `db-urls.yaml`) ou **Postgres no cluster** (somente dev/testes)?
4. **Parâmetros de ambiente:** definir `PROJECT_ID`, região (ex.: `southamerica-east1`), domínio público real (substituir `olympus.example.com`), endereço do Artifact Registry e bucket GCS para backups fora do cluster.
