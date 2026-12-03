# Deploy no GCP com Docker Compose (1 VM) — Olympus + módulos

Guia curto para rodar o Olympus **e os módulos** em **uma única VM do Compute Engine**, usando o `docker-compose.yml` que já existe
(sem Kubernetes) e **reconstruir tudo do zero a cada ~90 dias** com backup/restore pela tela `/settings`.
Para escala/HA use o [guia do GKE](deploy-gke.md).

## 1. Arquitetura recomendada

```mermaid
flowchart LR
  U[Usuário] -->|HTTPS 443 / HTTP 80| C
  subgraph VM["VM Compute Engine · Debian 12 · IP estático · firewall 80/443 (SSH só via IAP)"]
    C[Caddy<br/>Let's Encrypt] --> F[frontend nginx :8080]
    F -->|/api/| G[gateway :8080]
    G --> A[auth] & R[registry] & K[core]
    G -->|/api/modules/*| M[módulos<br/>vm-module :8090 ...]
    A & R & K --> P[(Postgres<br/>3 bancos)]
    M --> MD[(Postgres<br/>do módulo)]
  end
  VM -.->|cron diário: backup-to-gcs.sh| B[(Bucket GCS<br/>backups .zip.enc)]
  VM -.->|.env| S[(Secret Manager)]
```

A única porta exposta é a do Caddy (80/443). Frontend, gateway, Postgres e módulos ficam só na rede Docker `olympus-net`
(o `docker-compose.gcp.yml` remove as portas 3000/8088/5434 do host).

| Opção | Veredito | Por quê |
| --- | --- | --- |
| **1 VM + Docker Compose** | ✅ escolhida | Usa o compose existente, módulos continuam "um `docker compose` por módulo" na rede `olympus-net`, ~US$ 35–60/mês, reconstrução por script |
| Cloud Run | ❌ | Não há rede Docker compartilhada entre serviços/módulos, volumes (`files`, `backups`) e o gateway com rotas dinâmicas pedem outra arquitetura |
| GKE | ❌ para este caso | Taxa do cluster + operação de Kubernetes sem ganho para poucos usuários — ver [deploy-gke.md](deploy-gke.md) |
| Cloud SQL | ❌ | +US$ 10–50/mês; o backup lógico da UI já cobre o ciclo de 90 dias |

**Custo mensal aproximado** (us-central1, sem descontos; São Paulo ≈ +40%; confira na [calculadora](https://cloud.google.com/products/calculator)):

| Item | `e2-standard-2` (2 vCPU/8 GB, **padrão**) | `e2-medium` (2 vCPU/4 GB) |
| --- | --- | --- |
| VM | ≈ US$ 49 | ≈ US$ 25 (justo para build + módulos; o script cria 2 GB de swap) |
| Disco 50 GB `pd-balanced` + snapshots | ≈ US$ 6–7 | ≈ US$ 6–7 |
| IPv4 estático + bucket + Secret Manager | ≈ US$ 4 | ≈ US$ 4 |
| **Total** | **≈ US$ 60** | **≈ US$ 35** |

Imagens: o `up.sh` **builda na própria VM** (`docker compose up -d --build`; ~10–15 min na 1ª vez). Artifact Registry é opcional
(build em outro lugar + `docker push` + trocar `image:`); não é necessário aqui e **não foi implementado**.

## 2. Deploy do zero (4 comandos)

**Pré-requisitos (uma vez, no console, clique a clique):**

| Passo | Console | `gcloud` equivalente |
| --- | --- | --- |
| Projeto | [console.cloud.google.com](https://console.cloud.google.com) → seletor de projeto (topo) → **Novo projeto** → nome → **Criar** | `gcloud projects create MEU_PROJETO` |
| Faturamento | ☰ → **Faturamento** → **Vincular conta de faturamento** | `gcloud billing projects link MEU_PROJETO --billing-account=XXXXXX-XXXXXX-XXXXXX` |
| Terminal | Canto superior direito, ícone **`>_` (Ativar o Cloud Shell)** — já vem com `gcloud` e `git` | — |
| Domínio (opcional) | No seu provedor de DNS: registro **A** `olympus.exemplo.com` → IP que o script imprimir | — |

**No Cloud Shell:**

```bash
git clone https://github.com/macielbombonato/olympus.git && cd olympus   # repo privado? use um token: veja .env.gcp.example (GIT_TOKEN)
export PROJECT_ID=meu-projeto DOMAIN=olympus.exemplo.com                  # sem domínio: omita DOMAIN (usa <ip>.sslip.io)
./scripts/gcp/create-vm.sh          # idempotente; cria IP, firewall, bucket, segredo, VM e snapshot diário (~2 min)
# crie o registro DNS A -> IP impresso (se usar domínio) e aguarde ~15 min: a VM instala Docker, builda e sobe tudo sozinha
```

Pronto: `https://olympus.exemplo.com`, usuário `rootuser`, senha em:

```bash
gcloud compute ssh olympus --zone=southamerica-east1-b --tunnel-through-iap -- "sudo grep -E '^OLYMPUS_(ROOT|BACKUP)_PASSWORD=' /opt/olympus/olympus/.env"
```

**Anote `OLYMPUS_ROOT_PASSWORD` e `OLYMPUS_BACKUP_PASSWORD` no seu cofre de senhas** (sem a segunda, os backups `.zip.enc` não abrem).

O que o `create-vm.sh` cria (e onde ver no console):

| Recurso | Console | Detalhe |
| --- | --- | --- |
| APIs Compute, Secret Manager, IAP | ☰ → **APIs e serviços → Serviços ativados** | `gcloud services enable ...` |
| IP estático `olympus-ip` | ☰ → **Rede VPC → Endereços IP** | `gcloud compute addresses create` |
| Firewall `olympus-allow-web` (tcp 80/443) e `olympus-allow-iap-ssh` (tcp 22 só de `35.235.240.0/20`) | ☰ → **Rede VPC → Firewall** | remove `default-allow-ssh/rdp` (`HARDEN_DEFAULT_FW=false` para manter) |
| Bucket `PROJECT_ID-olympus-backups` (privado, apaga objetos > 120 dias) | ☰ → **Cloud Storage → Buckets** | `gcloud storage buckets create` |
| Conta de serviço `olympus-vm` (só: gravar no bucket, ler/gravar o segredo `olympus-env`) | ☰ → **IAM e administrador → Contas de serviço** | mínimo privilégio |
| Segredo `olympus-env` (guarda o `.env`) | ☰ → **Segurança → Secret Manager** | `gcloud secrets create` |
| VM `olympus` (Debian 12, tag `olympus`, startup script `vm-startup.sh`) | ☰ → **Compute Engine → Instâncias de VM** | Se preferir criar à mão: **Criar instância** → série **E2** `e2-standard-2` → disco **Debian 12, 50 GB, equilibrado** → *Identidade e acesso à API*: conta `olympus-vm` + **Permitir acesso total a todas as APIs da nuvem** → *Rede*: tag `olympus`, IP externo `olympus-ip` → *Gerenciamento → Automação*: cole `scripts/gcp/vm-startup.sh` → *Metadados*: `olympus-repo`, `olympus-domain`, `olympus-bucket`, `olympus-autostart=true` |
| Snapshot diário do disco (7 dias) | ☰ → **Compute Engine → Instantâneos → Agendamentos** | rede de segurança extra |

**Validar:** `docker compose ps` (tudo `healthy`), `curl -I https://olympus.exemplo.com/healthz` (200), login no navegador.
Acesso à VM: console → **Compute Engine → Instâncias → SSH** (usa IAP) ou
`gcloud compute ssh olympus --zone=ZONA --tunnel-through-iap`. Depois `sudo -i; cd /opt/olympus/olympus`.
Acompanhar a instalação: `sudo tail -f /var/log/olympus-startup.log`.

**Sem domínio:** `SITE_ADDRESS=<ip-com-hifens>.sslip.io` (automático; ex.: `34-95-1-2.sslip.io`) — HTTPS válido sem registrar nada
(se o Let's Encrypt limitar o domínio compartilhado, use um domínio próprio). Último recurso: `:80` (HTTP puro; senhas em texto claro).

## 3. Reconstrução a cada 90 dias

```mermaid
flowchart TD
  A["D-7 e D-1: backup para o bucket<br/>+ senhas no cofre"] --> B["VM/ambiente morre (~90 dias)"]
  B --> C["1 comando: create-vm.sh<br/>(DNS se o IP mudou)"]
  C --> D["VM sobe sozinha: Docker + .env do Secret Manager<br/>+ Olympus + módulos (~15 min)"]
  D --> E["Baixa o último backup do bucket<br/>e restaura em /settings"]
  E --> F["Checklist de validação<br/>+ novo backup"]
  F --> A
```

1. **Antes** (faça a cada ciclo, não só no último dia): o cron já envia 1 backup/dia (05:17 UTC) ao bucket. Force um agora e confira:
   `sudo /opt/olympus/olympus/scripts/gcp/backup-to-gcs.sh` e `gcloud storage ls -l gs://BUCKET/backups/`.
   Alternativa manual: **Administração → Configurações → Baixar backup** (`/settings`). Guarde no cofre `OLYMPUS_BACKUP_PASSWORD`.
   Se o **projeto inteiro** também for apagado, o bucket e o segredo morrem junto: baixe o último backup
   (`gcloud storage cp gs://BUCKET/backups/<arquivo> .`) ou defina `EXTRA_DEST=gs://bucket-de-outro-projeto/olympus` no cron.
2. **Criar o ambiente novo:** no Cloud Shell, `PROJECT_ID=... DOMAIN=... ./scripts/gcp/create-vm.sh` (com IP novo, atualize o registro DNS; com sslip.io não precisa).
3. **Aguardar** ~15 min. O `up.sh` (rodado pelo startup script) recupera o `.env` do Secret Manager (mesmos segredos), sobe o Olympus e os módulos de `scripts/gcp/modules.txt`.
   Se o segredo não existir mais, gera um `.env` novo — tudo funciona; só as senhas SMTP dos tenants terão de ser redigitadas (ver tabela abaixo).
4. **Restaurar:** baixe o backup do bucket para o seu computador (`gcloud storage cp gs://BUCKET/backups/<último> .`), entre como `rootuser` →
   **Administração → Configurações → Restaurar backup** → arraste o arquivo → senha → **Validar (simulação)** → **Restaurar** → digite `RESTAURAR BACKUP`
   ([detalhes](backup-restore.md#22-restaurar-backup)). Depois faça login com um usuário **do backup**.
5. **Módulos:** o restore já traz os módulos **cadastrados** (tabela `module` do registry) e os dados dos que têm contrato de backup; as rotas do gateway são
   atualizadas ao fim do restore. Se o relatório avisar "módulo não alcançável", rode `sudo ./scripts/gcp/up-modules.sh` e **repita o restore** (é idempotente).
   Módulo sem contrato (card **Módulos** em `/settings` mostra quem): restaure o `pg_dump` de `gs://BUCKET/modules/` (ver §4).
6. **Validar** (checklist):
   - [ ] login com usuário do backup; relatório do restore sem erros
   - [ ] usuários, grupos, tenants (com branding) conferem; avatares aparecem
   - [ ] módulos `UP` em **Módulos** e visíveis no menu
   - [ ] `docker compose ps` tudo saudável; `curl -I https://SEU_HOST/healthz` = 200
   - [ ] gere um backup novo (`backup-to-gcs.sh`) e confirme no bucket

**O que persiste onde** (código: `docker-compose.yml`, `docs/backup-restore.md` §1/§5):

| Dado | Onde fica | Sobrevive à VM? | Como recuperar |
| --- | --- | --- | --- |
| Bancos `olympus_auth/registry/core` (usuários, grupos, tenants, módulos cadastrados, auditoria) | volume `olympus_pgdata` | ❌ | backup da UI (restore em `/settings`) |
| Arquivos enviados (avatares) | volume `olympus_files` | ❌ | incluídos no backup (`includeFiles`, padrão ligado) |
| Backups gerados | volume `olympus_backups` (`/data/backups`) | ❌ | cópia no bucket (`gs://BUCKET/backups/`) |
| `.env` (segredos) | `/opt/olympus/olympus/.env` | ❌ | Secret Manager `olympus-env` (`up.sh` faz push/pull) + seu cofre |
| Chave JWT RS256 | `OLYMPUS_JWT_PRIVATE_KEY` no `.env` (gerada por `gen-env.sh`). Vazia = gerada no boot e guardada na tabela `signing_key`, que **não entra no backup** (`SigningKeyProvider`) | pelo `.env` | mesma chave entre ciclos; mesmo se mudar, **o restore já derruba todas as sessões** (`refresh_token` não entra no backup) — basta logar de novo |
| `OLYMPUS_ENCRYPTION_KEY` | `.env` | pelo `.env` | cifra senhas SMTP; com outra chave o dry-run avisa e as senhas SMTP precisam ser redigitadas |
| Bancos dos módulos | volume do módulo (ex. `vm-db-data`) | ❌ | contrato de backup (vai no `.zip`) ou `pg_dump` em `gs://BUCKET/modules/` |
| `.env` dos módulos | `/opt/olympus/modules/<módulo>/.env` | ❌ | recriado pelo `up-modules.sh` (senha de banco nova; o banco nasce vazio ou é restaurado) |
| Certificados HTTPS | volume `olympus_caddy_data` | ❌ | reemitidos sozinhos |

## 4. Módulos na mesma VM

Cada módulo é um repositório independente, com **seu próprio `docker compose`**, seu Postgres em rede privada e **sem porta no host**; entra na rede externa
`olympus-net` (criada pelo compose do Olympus). Falha de módulo derruba **só ele** (projetos Compose separados, `restart: unless-stopped`).

```mermaid
flowchart LR
  L["scripts/gcp/modules.txt<br/>(versionado no Git)"] --> U[up-modules.sh]
  U --> M1[módulo A<br/>docker compose up -d]
  U --> M2[módulo B<br/>docker compose up -d]
  M1 & M2 --- N[(olympus-net)]
```

| Ação | Como |
| --- | --- |
| **Adicionar** | 1) edite `scripts/gcp/modules.txt` (`<url-git> <pasta> [<serviço-db> <usuário-db> <nome-db>]`, ex. `https://github.com/macielbombonato/olympus-vibemanager.git olympus-vibemanager vm-db vm vm`) e dê commit/push; 2) na VM `sudo PULL=1 ./scripts/gcp/up.sh` (ou só `sudo ./scripts/gcp/up-modules.sh`); 3) **Módulos → Registrar módulo** com a URL **interna** `http://<container>:<porta>` (ex. `http://vm-module:8090`, nome do container na rede Docker — nunca `localhost`) → **Buscar manifest** → **Salvar**; 4) conceda as permissões do módulo a um grupo |
| **Atualizar** | `sudo PULL=1 ./scripts/gcp/up-modules.sh` (git pull + rebuild); depois, se o manifest mudou, **Módulos → Atualizar manifest** |
| **Remover** | **Módulos → Excluir**; `cd /opt/olympus/modules/<pasta> && docker compose down` (os dados ficam no volume; `down -v` só se quiser apagá-los); apague a linha do `modules.txt` |
| **Reconstruir no ambiente novo** | automático: o `up.sh` lê o `modules.txt`; o cadastro volta no restore |

O `up-modules.sh` cria o `.env` do módulo a partir do `.env.example` (`DB_PASSWORD` aleatório; se o módulo compila o SDK a partir do código-fonte,
define `OLYMPUS_SDK_DIR=/opt/olympus/olympus/platform/olympus-module-sdk`). Módulos que baixam o SDK do GitHub Packages precisam de `GITHUB_TOKEN`
no `.env` do módulo (o script avisa). Checklist do módulo: [ ] `docker compose ps` saudável · [ ] registrado e `UP` no admin · [ ] permissões concedidas · [ ] menu aparece.
Backup do módulo: use o contrato ([backup-restore.md §9](backup-restore.md#9-contrato-de-backup-para-módulos)) ou informe serviço/usuário/banco no `modules.txt`
para o `backup-to-gcs.sh` gravar um `pg_dump` criptografado; restaurar:
`openssl enc -d -aes-256-cbc -pbkdf2 -pass pass:SENHA -in x.dump.enc -out x.dump` e `docker compose exec -T <db> pg_restore -U <user> -d <db> --clean --if-exists < x.dump`.

## 5. Variáveis (`.env`) — só o que você precisa configurar

`./scripts/gcp/gen-env.sh` preenche tudo (modelo: [`.env.gcp.example`](../.env.gcp.example)); o `.env` real é ignorado pelo Git. Catálogo completo: [environment-variables.md](environment-variables.md).

| Variável | Obrig. | Segredo | Padrão | Valor sugerido / como gerar |
| --- | --- | --- | --- | --- |
| `COMPOSE_FILE` | sim | não | — | `docker-compose.yml:docker-compose.gcp.yml` |
| `OLYMPUS_ENV` | sim | não | vazio | `production` (já vem no modelo). **Nunca `local`**: é o que impede o mock OIDC de desenvolvimento de subir ([sso.md](sso.md#teste-local-com-o-mock-oidc)) |
| `SITE_ADDRESS` | sim | não | — | `olympus.exemplo.com` · `34-95-1-2.sslip.io` · `:80` |
| `OLYMPUS_PUBLIC_URL` | sim | não | `http://localhost:3000` | `https://olympus.exemplo.com` (links de reset **e** CORS do gateway) |
| `POSTGRES_PASSWORD` | sim | **sim** | `olympus` (recusado em `prod`) | `openssl rand -hex 24` — só vale no 1º boot do volume |
| `OLYMPUS_INTERNAL_KEY` | sim | **sim** | `dev-internal-key-change-me` (recusado) | `openssl rand -hex 32` |
| `OLYMPUS_ROOT_PASSWORD` | sim | **sim** | `Olympus#Dev2026` (recusado) | `Oly-$(openssl rand -hex 10)` (mín. 8 caracteres) |
| `OLYMPUS_ENCRYPTION_KEY` | sim | **sim** | chave dev (recusada) | `openssl rand -base64 32` |
| `OLYMPUS_JWT_PRIVATE_KEY` | recomendada | **sim** | vazia (gera e guarda no banco) | PKCS#8 em 1 linha, `\n` literais, entre aspas simples (o `gen-env.sh` gera) |
| `OLYMPUS_BACKUP_PASSWORD` | recomendada | **sim** | vazia (backup sem criptografia) | `openssl rand -hex 16` (≥ 12) — **guarde no cofre** |
| `OLYMPUS_ROOT_EMAIL`, `SMTP_*` | não | `SMTP_PASSWORD` | `root@olympus.local`, vazio | e-mail do root; SMTP opcional |
| `GIT_TOKEN` | só repo privado | **sim** | — | PAT com leitura (alternativa: `GIT_TOKEN=... create-vm.sh`) |

Variáveis do `create-vm.sh` (ambiente): `PROJECT_ID` (**obrigatória**), `DOMAIN` (vazio = sslip.io), `REGION` (`southamerica-east1`), `ZONE` (`REGION-b`),
`MACHINE_TYPE` (`e2-standard-2`), `DISK_GB` (`50`), `BUCKET` (`PROJECT_ID-olympus-backups`), `REPO_URL`, `AUTOSTART` (`true`), `SNAPSHOT_SCHEDULE` (`true`), `HARDEN_DEFAULT_FW` (`true`).
Nada disso é segredo.

Fatos do código: `SPRING_PROFILES_ACTIVE=prod` (setado em `docker-compose.gcp.yml`) faz auth/registry/core/gateway **recusarem subir** com segredos de dev
(`StartupGuard`/`SecretPolicy`, `ProdSecretsCheck`, `ProdSecretRules`) e liga HSTS no gateway. O nginx do frontend fala `X-Forwarded-Proto=http` com o gateway;
por isso `OLYMPUS_CORS_ORIGINS` recebe a URL pública (senão a UI levaria `Invalid CORS request`).

## 6. Troubleshooting e segurança

| Sintoma | Causa provável → ação |
| --- | --- |
| Certificado não emite / navegador mostra erro TLS | DNS ainda não aponta para o IP (`dig +short SEU_HOST` deve dar o IP); firewall (`gcloud compute firewall-rules list`: precisa `olympus-allow-web`); veja `docker compose logs caddy` (ele retenta sozinho). Rede corporativa pode bloquear 80/443 |
| Build "Killed" / containers reiniciando | Falta de memória: `free -h`, `dmesg \| grep -i oom`; use `e2-standard-2`, mantenha o swap, `COMPOSE_PARALLEL_LIMIT=1 ./scripts/gcp/up.sh` |
| `Refusing to start with insecure production configuration` | `.env` com valor de desenvolvimento/vazio — regenere com `gen-env.sh` (num `.env` novo) |
| Login com `Invalid CORS request` | `OLYMPUS_PUBLIC_URL` diferente do endereço digitado no navegador |
| Backup/restore `503 STORAGE_UNAVAILABLE` | Volume `olympus_backups` com dono root (volume antigo): `docker run --rm -v olympus_backups:/data/backups alpine chown -R 1000:1000 /data/backups` (não precisa reiniciar) |
| Mudei `POSTGRES_PASSWORD` e o banco recusa | A senha só vale na criação do volume; não a altere depois (ou use `ALTER USER`) |
| Módulo não fica `UP` | `docker network ls \| grep olympus-net`; `cd /opt/olympus/modules/<m> && docker compose logs --tail 100`; URL de registro deve ser a **interna** |
| Startup não terminou | `sudo tail -f /var/log/olympus-startup.log`; reexecutar é seguro: `sudo /opt/olympus/olympus/scripts/gcp/up.sh` |

**Regras de ouro:** **nunca** `docker compose down -v` (apaga bancos, arquivos e backups; para parar use `docker compose stop`); ao reconfigurar use
`docker compose up -d --build --remove-orphans`.

**Segurança básica:** só 80/443 abertos (SSH apenas via IAP, `35.235.240.0/20`); nenhuma porta de banco/gateway/frontend no host; `/internal/**` bloqueado no gateway;
conta de serviço com mínimo de permissões; bucket privado com *public access prevention*; backups criptografados (AES-256-GCM, senha no `.env`);
`unattended-upgrades` instalado (patches do SO automáticos); logs de container limitados a 30 MB. Opcional: OS Login e VPN/Zscaler como origem do SSH.

## 7. Arquivos desta entrega

| Arquivo | Função |
| --- | --- |
| `docker-compose.gcp.yml` | Override de produção (perfil `prod`, sem portas no host, Caddy). Só vale se ativado; o uso local não muda |
| `docker/caddy/Caddyfile` | Proxy HTTPS → `frontend:8080` (streaming para backups de 2 GB) |
| `.env.gcp.example` | Modelo do `.env` de produção (placeholders) |
| `scripts/gcp/create-vm.sh` | Infra completa e idempotente (IP, firewall, bucket, SA, segredo, VM, snapshot) |
| `scripts/gcp/vm-startup.sh` | Startup script da VM: Docker, swap, updates, clone, `up.sh` |
| `scripts/gcp/up.sh` · `up-modules.sh` | Sobe/atualiza Olympus e módulos (`modules.txt`) |
| `scripts/gcp/backup-to-gcs.sh` | Backup não interativo (`/internal/backups`) → bucket, cron diário, `pg_dump` opcional de módulos |
| `scripts/gcp/gen-env.sh` · `secrets.sh` | Gera o `.env` com segredos reais · push/pull no Secret Manager |
