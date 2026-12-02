# Backup e restauração da plataforma

Guia de uso, operação e contrato técnico do backup/restauração **de toda a plataforma Olympus** (todos os tenants).
Pensado para ambientes efêmeros — por exemplo, um cluster Kubernetes recriado a cada 90 dias — em que é preciso
**baixar** periodicamente um arquivo com todos os dados e **subir** a última versão dele na instância nova.

> Decisão arquitetural: [ADR 0012](adr/0012-platform-backup-restore.md). Detalhes de Kubernetes (PVC, Ingress, CronJob
> e o runbook de cluster novo): [`k8s/README.md`](../k8s/README.md#backup-e-restauração-cluster-recriado-a-cada-90-dias).

## Sumário

1. [O que entra e o que não entra no backup](#1-o-que-entra-e-o-que-não-entra-no-backup)
2. [Usando a tela "Backup e restauração"](#2-usando-a-tela-backup-e-restauração)
3. [Como funciona por dentro](#3-como-funciona-por-dentro)
4. [Formato do arquivo](#4-formato-do-arquivo)
5. [Segurança](#5-segurança)
6. [Runbook: plataforma caiu / cluster novo](#6-runbook-plataforma-caiu--cluster-novo)
7. [Frequência, retenção e teste de restauração](#7-frequência-retenção-e-teste-de-restauração)
8. [Automação (CronJob / scripts)](#8-automação-cronjob--scripts)
9. [Contrato de backup para módulos](#9-contrato-de-backup-para-módulos)
10. [Configuração](#10-configuração)
11. [Códigos de erro e troubleshooting](#11-códigos-de-erro-e-troubleshooting)
12. [Limitações e fora do escopo](#12-limitações-e-fora-do-escopo)

---

## 1. O que entra e o que não entra no backup

| Componente | Conteúdo | No backup? |
| --- | --- | --- |
| `olympus_auth` | tenants (inclui branding, SMTP cifrado e tenant mestre `parent_tenant_id`), grupos, usuários (hash de senha), vínculos usuário↔grupo, tenants autorizados (`user_tenant`), permissões de grupos e usuários | ✅ |
| `olympus_auth` | `refresh_token`, `password_reset_token` (sessões e links de reset) | ❌ de propósito — todos precisam logar de novo |
| `olympus_auth` | `signing_key` (chave RSA de assinatura de JWT gerada em dev) | ❌ de propósito — ver [5.3](#53-chave-jwt-e-chave-de-criptografia-fora-do-backup) |
| `olympus_registry` | módulos cadastrados e o catálogo de permissões de cada módulo | ✅ |
| `olympus_core` | campos customizados e valores, metadados de arquivos, trilha de auditoria | ✅ |
| Volume de arquivos (`OLYMPUS_FILES_DIR`) | avatares e demais uploads | ✅ (opcional, padrão ligado) |
| Bancos dos **módulos** | dados de negócio de cada módulo | ✅ se o módulo implementa o [contrato](#9-contrato-de-backup-para-módulos); senão ❌ (use `pg_dump`) |
| `flyway_schema_history` | histórico de migrations | ❌ — a instância nova cria o schema com o próprio Flyway |
| Segredos (`secrets.env`, `OLYMPUS_ENCRYPTION_KEY`, `OLYMPUS_JWT_PRIVATE_KEY`, senha do backup) | configuração | ❌ — guarde fora do cluster (cofre de senhas / secret manager) |

O backup é **da plataforma inteira** (todos os tenants). Backup/restore **por tenant** está fora do escopo (ver [12](#12-limitações-e-fora-do-escopo)).

Cada serviço exporta uma *allowlist* explícita de tabelas. Testes de cobertura (`AuthBackupCoverageTest`,
`RegistryBackupCoverageTest`, `CoreBackupCoverageTest`) leem todas as migrations Flyway do serviço e falham se uma
tabela nova não estiver na allowlist **nem** na lista de exclusões deliberadas (`refresh_token`,
`password_reset_token`, `signing_key`) — assim, uma tabela de configuração criada no futuro não fica fora do backup
por esquecimento.

---

## 2. Usando a tela "Backup e restauração"

Menu lateral → **Administração → Configurações** (`/settings`), seção **Backup e restauração**. O endereço antigo
`/backup` redireciona para `/settings` (favoritos e links antigos continuam funcionando). O item **Configurações** só
aparece para quem tem `BACKUP_EXPORT` e/ou `BACKUP_IMPORT` (o `rootuser` e membros do `Root Group` sempre veem) — hoje
a página só tem a seção de backup, então nenhuma outra permissão abre a página. As duas permissões **não** são
concedidas automaticamente a ninguém: conceda-as de forma explícita, a um grupo pequeno de administradores.

| Ação | Permissão |
| --- | --- |
| Ver a página, a lista de módulos e o andamento dos jobs | `BACKUP_EXPORT` **ou** `BACKUP_IMPORT` |
| **Baixar backup** (gerar + download), baixar e excluir backups armazenados | `BACKUP_EXPORT` |
| **Restaurar backup**: enviar arquivo, validar (dry-run) e restaurar | `BACKUP_IMPORT` |

Sem a permissão de uma das ações, o card dela continua visível, mas sem o botão e com a explicação de qual permissão
falta. O backend continua sendo a autoridade: chamadas diretas à API sem a permissão recebem `403`.

### 2.1 Baixar backup

1. No card **Baixar backup**, confira a lista **O que o backup inclui**: todos os usuários (com hash de senha),
   grupos e vínculos, permissões de grupos **e** diretas de usuários, tenants com branding, campos personalizados e
   valores, módulos registrados (rotas, menus, permissões, traduções), trilha de auditoria, arquivos enviados
   (opcional) e dados dos módulos com o [contrato de backup](#9-contrato-de-backup-para-módulos) (opcional).
2. Clique em **Baixar backup**. Antes de qualquer coisa, a tela mostra o aviso **"O servidor pode ficar instável"**:
   gerar e baixar um backup completo lê todos os bancos, arquivos e módulos de uma vez, e a plataforma pode ficar lenta
   ou instável para todos enquanto isso acontece — prefira fazer fora do horário de pico. **Nada começa** até você
   clicar em **Entendi, continuar** (Cancelar fecha sem gerar nada).
3. Em **Opções do backup**, digite uma **senha de criptografia** (mínimo de 12 caracteres; recomendado) e confirme.
   Sem senha, o arquivo sai sem criptografia e é preciso marcar a confirmação "Entendo que o arquivo não será
   criptografado".
4. Mantenha marcados **Incluir arquivos enviados** e **Incluir dados de módulos** (padrão) e clique em
   **Gerar e baixar**. Um painel mostra o progresso etapa por etapa (preparação, auth, registry, core, arquivos,
   módulos, finalização). Quando o job termina com sucesso, o **download começa sozinho** (ticket de uso único,
   streaming direto pelo navegador, sem carregar o arquivo na memória da página).
5. Se você saiu da página antes do fim, o job continua no servidor: o backup aparece em **Backups no servidor** e o
   botão **Baixar** de lá (ou **Baixar este backup**, no painel do job) mostra o mesmo aviso de carga antes de baixar.
6. **Guarde o arquivo e a senha fora do cluster** (bucket, cofre, máquina segura). O volume do cluster será apagado.

> Se algum módulo não suporta backup ou falhou durante a exportação, o backup **termina mesmo assim**, com aviso.
> O card **Módulos** mostra quantos módulos têm os dados incluídos ("2 de 3 módulos…"), quem está fora e por quê.

### 2.2 Restaurar backup

1. No card **Restaurar backup** (aviso: **esta ação não pode ser desfeita**), clique em **Restaurar backup**: a
   página leva você à área **Restaurar a partir de um arquivo**. Arraste o arquivo `.zip`/`.zip.enc` (ou escolha um
   backup já armazenado no servidor, botão **Restaurar** na lista).
2. Informe a senha (se o arquivo for criptografado).
3. Clique em **Validar (simulação)**: o servidor descriptografa, confere todos os checksums, compara as versões de
   schema e carrega cada banco numa transação que é **desfeita** no final. Nada muda. Leia o relatório e os avisos. O
   botão **Restaurar** só é liberado depois de uma validação bem-sucedida do mesmo arquivo com a mesma senha.
4. Clique em **Restaurar**. A janela de confirmação repete que a ação **não pode ser desfeita**, que substitui
   usuários, grupos, permissões, tenants, módulos e configurações e que desconecta todo mundo, e mostra o nome do
   arquivo. Digite **exatamente** a frase `RESTAURAR BACKUP` (em inglês: `RESTORE BACKUP`) — a comparação é estrita
   (maiúsculas, sem espaços a mais ou a menos). O botão **Restaurar agora** fica desabilitado até a frase bater, e
   **Enter não confirma**: só o clique no botão. (Na API, o campo `confirmation` continua sendo `RESTORE`.)
5. Ao terminar, a tela informa que as sessões foram invalidadas e leva você ao login. **Entre com um usuário que
   existia no backup** (inclusive a senha que ele tinha naquela época).

```mermaid
flowchart LR
  A[Upload do arquivo] --> B[Dry-run<br/>checksums + schema + carga com rollback]
  B -->|OK| C{Digitar RESTAURAR BACKUP}
  B -->|erro| X[Nada foi alterado]
  C --> D[auth → registry → core<br/>1 transação por banco]
  D --> E[arquivos enviados]
  E --> F[módulos com contrato]
  F --> G[refresh das rotas do gateway<br/>+ health dos módulos]
  G --> H[Login de novo]
```

---

## 3. Como funciona por dentro

O **core-service** orquestra tudo; cada serviço da plataforma exporta/importa o **próprio** banco por endpoints
internos (`/internal/backup/**`, protegidos por `X-Internal-Key` e bloqueados no gateway). Nenhum serviço acessa o
banco de outro (ADR 0006 continua valendo).

```mermaid
sequenceDiagram
  participant UI as UI (admin)
  participant C as core-service
  participant A as auth-service
  participant R as registry-service
  participant M as módulo (opcional)
  participant G as gateway
  UI->>C: POST /api/core/backups (202 + job)
  C->>A: GET /internal/backup/info e /export (X-Internal-Key)
  C->>R: GET /internal/backup/export
  C->>C: dump local do olympus_core + arquivos
  C->>R: GET /internal/modules?withBackup=true
  C->>A: POST /internal/service-tokens (aud module:key, scope backup:export)
  C->>M: GET {baseUrl}/internal/olympus/backup/export (Bearer token de serviço)
  C->>C: manifest.json + zip (+ AES-256-GCM)
  UI->>C: POST /backups/{id}/download-ticket → GET /backups/{id}/download?ticket=…
  Note over UI,C: restauração
  UI->>C: POST /backups/uploads (corpo bruto) → POST /backups/restore
  C->>A: POST /internal/backup/import?dryRun=true|false
  C->>R: POST /internal/backup/import?dryRun=true|false
  C->>M: POST {baseUrl}/internal/olympus/backup/import?dryRun=…
  C->>G: POST /gateway/routes/refresh (X-Internal-Key)
  C->>R: POST /internal/modules/health-check
```

- **Jobs assíncronos:** geração, validação e restauração rodam em background (virtual threads); a UI acompanha por
  polling em `GET /backups/jobs/{id}`. Só **um** job roda por vez (`409 BUSY`) e cada usuário pode iniciar até
  `jobsPerHour` jobs por hora (`429`). O histórico recente (20 jobs) fica em memória e some num restart do
  core-service — os arquivos e seus metadados (`.json` ao lado) ficam no volume.
- **Dump por serviço (NDJSON):** uma linha de cabeçalho (serviço, versão Flyway, metadados), depois, por tabela,
  `{"type":"table","columns":[...]}`, uma linha por registro (array de strings/`null`, valores convertidos com
  `CAST(col AS text)`) e `{"type":"tableEnd","rows":N}`; termina com `{"type":"end"}`. A exportação usa uma
  transação `REPEATABLE READ` somente-leitura (foto consistente do banco).
- **Importação:** só tabelas da **allowlist** de cada serviço e só colunas que existem no banco de destino (colunas
  desconhecidas são ignoradas e reportadas). SQL **parametrizado** (`CAST(? AS <tipo>)`), lotes de 500, `DELETE` em
  ordem reversa de dependência, `INSERT` em ordem direta e `setval` das sequências no final — tudo numa **única
  transação por banco**. No dry-run a mesma transação é desfeita.
- **Idempotente:** restaurar o mesmo arquivo duas vezes dá o mesmo resultado; restaurar sobre dados existentes
  substitui tudo; restaurar numa instância vazia (primeiro boot) funciona.

Allowlists (ordem pais → filhos):

| Serviço | Tabelas |
| --- | --- |
| auth | `tenant`, `permission_group`, `app_user`, `user_group`, `group_permission`, `user_permission`, `user_tenant`, `sso_provider`, `sso_identity` |
| registry | `module`, `module_permission` |
| core | `custom_field`, `custom_field_value`, `stored_file`, `audit_event` |

**Hierarquia de tenants e compatibilidade (auth, migração `V4`):**
- A FK `tenant.parent_tenant_id → tenant.id` é `DEFERRABLE INITIALLY DEFERRED`, então um filho pode ser inserido
  antes do mestre (as linhas são lidas por chave primária). O motor executa `SET CONSTRAINTS ALL IMMEDIATE` antes de
  concluir cada transação: um mestre inexistente faz o restore (e o dry-run) falhar, sem gravar nada.
- **Backups antigos** (anteriores à `V4`) não têm `parent_tenant_id` nem `user_tenant`: a coluna fica `null` (sem
  mestre) e, após o commit, o hook `UserTenantBackfillHooks` insere o tenant principal de cada usuário em
  `user_tenant` (`ON CONFLICT DO NOTHING`, também roda em backups novos sem efeito). Nada é feito no dry-run.

**Provedores de SSO (auth, migração `V5`):**
- `sso_provider` (com o client secret **cifrado** por `OLYMPUS_ENCRYPTION_KEY`) e `sso_identity` (vínculo
  provedor + `sub` → usuário) entram no backup. Backups anteriores à `V5` não têm essas tabelas: elas ficam vazias.
- Restaurar com outra `OLYMPUS_ENCRYPTION_KEY` deixa os segredos ilegíveis: o login SSO responde
  `provider_unavailable` até que os segredos sejam regravados em **Administração → Login único (SSO)**
  ([sso.md](sso.md)).

---

## 4. Formato do arquivo

Nome: `olympus-backup-AAAAMMDDTHHMMSSZ-xxxxxx.zip` (sem senha) ou `….zip.enc` (com senha).

```
manifest.json                 # escrito por último; lista tudo o que há no zip
services/auth.ndjson
services/registry.ndjson
services/core.ndjson
files/<caminho relativo>      # opcional
modules/<key>.bin             # opcional, conteúdo opaco definido pelo módulo
```

`manifest.json`:

```json
{
  "format": "olympus-backup",
  "formatVersion": 1,
  "createdAt": "2026-11-21T12:00:00Z",
  "createdBy": "rootuser",
  "platformVersion": "1.0.0",
  "includesFiles": true,
  "includesModules": true,
  "services": [{ "name": "auth", "schemaVersion": "7", "tables": 6, "rows": 42, "entry": "services/auth.ndjson" }],
  "modules": [{ "key": "crm", "name": "CRM", "version": "1.2.0", "entry": "modules/crm.bin" }],
  "modulesSkipped": [{ "key": "billing", "name": "Billing", "reason": "The module does not declare the backup capability" }],
  "files": { "count": 12, "bytes": 345678 },
  "entries": [{ "name": "services/auth.ndjson", "size": 1234, "sha256": "…" }],
  "warnings": []
}
```

**Criptografia (`.zip.enc`):** o zip inteiro é cifrado em streaming.

| Item | Valor |
| --- | --- |
| Algoritmo | AES-256-GCM em segmentos de 1 MiB (cada segmento autenticado; o último é marcado, então truncar o arquivo é detectado) |
| Derivação de chave | PBKDF2-HMAC-SHA256, 600.000 iterações (configurável, 1.000–10.000.000), salt aleatório de 16 bytes |
| Cabeçalho | `OLYBKENC`, versão, KDF, iterações, salt, prefixo de nonce, tamanho do segmento e um *key check* (HMAC) — o cabeçalho é AAD de todos os segmentos |
| Senha errada | detectada antes de processar qualquer dado (`WRONG_PASSWORD`) |

Não há como recuperar um backup cifrado sem a senha. **Guarde a senha junto dos outros segredos da plataforma.**

---

## 5. Segurança

### 5.1 Controles implementados

| Risco | Controle |
| --- | --- |
| Acesso indevido | `BACKUP_EXPORT` / `BACKUP_IMPORT` dedicadas (nível de plataforma, não concedidas a ninguém por padrão); root tem acesso total |
| Endpoints internos expostos | `/internal/**` exige `X-Internal-Key` em todos os serviços e é bloqueado pelo gateway (`404`) |
| Token de serviço reutilizado na plataforma | o token para módulos tem `aud` `module:<key>`, claims `svc`/`scope`, nenhuma permissão, 15 min de validade; serviços da plataforma e o gateway **recusam** qualquer token com `svc` |
| Link de download vazado | ticket de uso único, válido por 2 minutos, amarrado ao backup; o download é auditado com o usuário que pediu o ticket |
| Arquivo malicioso (zip-slip, zip bomb) | nomes de entrada validados por allowlist (`manifest.json`, `services/…`, `modules/…`, `files/…` com caracteres seguros, sem `..`), limite de bytes extraídos (20 GB) e de entradas (1 milhão), duplicatas recusadas |
| Arquivo adulterado/corrompido | SHA-256 + tamanho de toda entrada conferidos contra o manifest **antes** de qualquer escrita; entradas não listadas são recusadas; GCM autentica o arquivo cifrado |
| Injeção SQL | allowlist de tabelas, colunas conferidas no catálogo do Postgres (`pg_attribute`) e citadas, valores sempre como parâmetro |
| Upload gigante | corpo bruto em streaming direto para disco, limite `OLYMPUS_BACKUP_MAX_UPLOAD` (2 GB) conferido pelo `Content-Length` e durante a leitura (`413`) |
| Abuso | um job por vez (`409`), limite por usuário por hora (`429`) |
| Vazamento em logs | senhas nunca são logadas nem auditadas (`toString` mascarado, `char[]` zerado após o uso); conteúdo de linhas nunca aparece em logs nem em mensagens de erro |
| Rastreabilidade | auditoria (`core-service` / entidade `backup`): `EXPORT`, `DOWNLOAD`, `DELETE`, `UPLOAD`, `VALIDATE`, `RESTORE` e `*_FAILED` |

### 5.2 Sessões depois do restore

`refresh_token` não entra no backup e é apagado junto com os usuários: **todas as sessões caem** e todos precisam
logar de novo. Um *access token* emitido antes do restore continua criptograficamente válido até expirar
(`OLYMPUS_ACCESS_TOKEN_TTL`, padrão 15 min); a UI força o logout logo após o restore. Se quiser cortar isso também,
reinicie o auth-service com uma nova `OLYMPUS_JWT_PRIVATE_KEY` (invalida todos os tokens na hora).

### 5.3 Chave JWT e chave de criptografia fora do backup

| Opção | Prós | Contras | Decisão |
| --- | --- | --- | --- |
| Incluir `signing_key` (chave privada RSA) no backup | tokens antigos continuam válidos após restaurar | quem tiver o arquivo pode **forjar tokens de root**; o arquivo vira tão sensível quanto o cofre de segredos; restaurar em homologação clonaria a identidade de produção | ❌ |
| **Não incluir; a instância usa a própria chave** | o arquivo de backup nunca permite emitir tokens; restaurar em outro ambiente não clona a identidade | tokens emitidos pela instância antiga deixam de valer (todos já precisam logar de novo de qualquer forma) | ✅ |

- Em **produção**, configure `OLYMPUS_JWT_PRIVATE_KEY` pelo Secret e use **a mesma** em todos os clusters: a chave
  continua estável sem nunca estar no backup.
- `OLYMPUS_ENCRYPTION_KEY` cifra as senhas SMTP dos tenants. O backup leva só uma **impressão digital** (hash
  truncado) dela; se a instância nova usar outra chave, o dry-run avisa e as senhas SMTP precisarão ser redigitadas.
  **Use a mesma chave no cluster novo.**

---

## 6. Runbook: plataforma caiu / cluster novo

O passo a passo completo para Kubernetes está em
[`k8s/README.md` → Runbook](../k8s/README.md#runbook-recuperar-em-um-cluster-novo). Resumo:

```mermaid
flowchart TD
  S[Cluster novo] --> A[Aplicar overlay com OS MESMOS secrets<br/>ENCRYPTION_KEY, JWT_PRIVATE_KEY, INTERNAL_KEY…]
  A --> B[Bancos vazios: primeiro boot cria schema + rootuser]
  B --> C[Login rootuser com OLYMPUS_ROOT_PASSWORD]
  C --> D[Administração → Configurações → Restaurar backup<br/>upload do último .zip.enc]
  D --> E[Dry-run → conferir relatório]
  E --> F[Restaurar → digitar RESTAURAR BACKUP]
  F --> G[Login com um usuário DO BACKUP]
  G --> H[Subir módulos; restaurar pg_dump dos módulos sem contrato]
  H --> I[Validar: usuários, grupos, tenants, auditoria, arquivos, módulos UP]
```

**Checklist antes do cluster ser apagado** (faça a cada ciclo, não só no último dia):

- [ ] Backup gerado e **baixado/enviado para fora do cluster** (bucket ou máquina segura) — confira o tamanho.
- [ ] Senha do backup guardada no cofre.
- [ ] `secrets.env` (inclui `OLYMPUS_ENCRYPTION_KEY`, `OLYMPUS_INTERNAL_KEY`, `OLYMPUS_ROOT_PASSWORD`) e
      `OLYMPUS_JWT_PRIVATE_KEY` guardados no cofre.
- [ ] Módulos **sem** contrato de backup (o card *Módulos* mostra quais): `pg_dump` de cada um guardado fora do cluster.
- [ ] Restore testado recentemente num ambiente descartável (ver [7](#7-frequência-retenção-e-teste-de-restauração)).

**Checklist depois do restore:**

- [ ] Login com um usuário do backup funciona; o relatório do restore não tem erros.
- [ ] Usuários, grupos e tenants (com branding) conferem.
- [ ] Arquivos enviados (avatares) aparecem.
- [ ] Módulos cadastrados aparecem e ficam `UP` depois que os containers dos módulos sobem.
- [ ] Se o relatório avisou que um módulo não estava disponível: suba o módulo e **rode o restore de novo** (é seguro repetir).
- [ ] Gere um backup novo na instância restaurada (confirma que a cadeia de backup voltou a funcionar).

---

## 7. Frequência, retenção e teste de restauração

| Item | Recomendação |
| --- | --- |
| Frequência | **diária** via CronJob (padrão 02:00 America/Sao_Paulo) + backup manual antes de qualquer mudança grande e **antes** da data de destruição do cluster |
| Retenção local | `OLYMPUS_BACKUP_RETENTION_COUNT=10` e `OLYMPUS_BACKUP_RETENTION_DAYS=30` (o que estourar qualquer limite é removido; o core faz isso a cada backup e de hora em hora) — o volume é apagado junto com o cluster, então ela só serve para downloads rápidos |
| Retenção externa | *lifecycle rule* no bucket (ex.: 30 diários + 12 mensais); versionamento/objeto imutável se disponível |
| Teste de restauração | **mensal** e sempre antes do fim de um ciclo de 90 dias: suba uma stack descartável (Docker Compose local), restaure o último backup externo e siga o checklist pós-restore. Em dev/homologação: `BACKUP_SMOKE_CONFIRM=yes ./scripts/backup-smoke.sh` |
| Monitoramento | alerta se o CronJob falhar (`kube_job_status_failed`) ou se o objeto mais novo do bucket tiver mais de 26 h |

Um backup que nunca foi restaurado não é um backup confiável: o dry-run ajuda, mas não substitui um teste completo.

---

## 8. Automação (CronJob / scripts)

Endpoints internos do core-service (só dentro do cluster/rede Docker, header `X-Internal-Key`; o gateway bloqueia):

| Método | Caminho | Resposta |
| --- | --- | --- |
| `POST` | `/internal/backups` | corpo opcional `{ "password"?, "includeFiles"?, "includeModules"? }`; **síncrono**: `200` + job `SUCCEEDED` (com `backupId`) ou `500` + job `FAILED`; `409` se outro job estiver rodando |
| `GET` | `/internal/backups/{id}/download` | o arquivo (`Content-Disposition: attachment`) |

O componente Kustomize opcional [`k8s/components/backup-cronjob`](../k8s/components/backup-cronjob/README.md) usa
esses endpoints e envia o arquivo para S3 (padrão), GCS, Azure Blob ou qualquer destino do rclone.

Exemplo manual dentro da rede Docker (nunca coloque a chave em arquivos versionados):

```bash
docker compose exec core-service sh -c '
  curl -sS -X POST -H "X-Internal-Key: $OLYMPUS_INTERNAL_KEY" -H "Content-Type: application/json" \
       -d "{\"includeFiles\":true}" http://localhost:8083/internal/backups'
```

Pela API pública (com token de um usuário com as permissões), o fluxo é o mesmo da UI:
`POST /api/core/backups` → `GET /api/core/backups/jobs/{id}` até `SUCCEEDED` →
`POST /api/core/backups/{id}/download-ticket` → `GET` na `url` retornada.
`scripts/backup-smoke.sh` implementa esse ciclo completo (backup → upload → dry-run → restore → idempotência).

---

## 9. Contrato de backup para módulos

Cada módulo tem banco próprio (ADR 0009) e **só o módulo** sabe como exportá-lo. O contrato é **opcional**: módulo
que não implementa fica fora do arquivo, com aviso na UI e no relatório; módulo indisponível ou com erro **nunca**
derruba o backup nem o restore da plataforma (vira aviso).

### 9.1 Declarar no manifest

```json
{
  "key": "crm",
  "capabilities": ["backup"],
  "backup": {
    "exportPath": "/internal/olympus/backup/export",
    "importPath": "/internal/olympus/backup/import"
  }
}
```

`capabilities: ["backup"]` sozinho usa os caminhos padrão acima. Os caminhos **precisam** começar com `/internal/`
(o gateway bloqueia `/internal/**`, então eles nunca ficam expostos ao navegador). O registry relê a capability do
manifest a cada consulta; não é preciso recadastrar o módulo.

**Módulos com `olympus-module-sdk`:** o `ModuleManifest` do SDK tem os campos `capabilities` e `backup`. Basta
chamar `.backup()` no builder (caminhos padrão) ou `.backup(exportPath, importPath)`:

```java
ModuleManifest.builder()
        .key("crm")
        // ...
        .backup() // capabilities: ["backup"] + /internal/olympus/backup/export|import
        .build();
```

O `build()` valida os caminhos (precisam casar com `^/internal/…`, sem `..`, diferentes entre si e **fora** de
`publicPaths`). Manifests antigos, sem os campos, continuam válidos (o módulo simplesmente fica fora do backup), e o
log de startup do SDK mostra a linha `Platform backup: …` dizendo se o módulo participa. No cadastro/atualização do
módulo, o registry também rejeita (`502`) um manifest que declara a capability com caminhos fora de `/internal/`.

### 9.2 Endpoints que o módulo expõe

| Método | Caminho | Escopo exigido | Corpo | Resposta |
| --- | --- | --- | --- | --- |
| `GET` | `exportPath` | `backup:export` | — | `200` `application/octet-stream`: formato livre (recomendado: NDJSON como o da plataforma ou `pg_dump -Fc`), até `maxModuleSize` (5 GB) |
| `POST` | `importPath?dryRun=true\|false` | `backup:import` | o mesmo conteúdo devolvido pelo export | `200` JSON com um resumo (ex.: `{ "rows": 120, "warnings": [] }`); erro = `problem+json` (`detail` aparece no relatório) |

Regras:

- **Autenticação:** `Authorization: Bearer <token de serviço>` emitido pelo auth-service. Valide **assinatura (JWKS)**,
  `iss`, `exp`, `aud` contendo `module:<sua-key>`, claim `svc` = `olympus-backup` e `scope` igual ao da tabela.
  Recuse tokens de usuário nesses caminhos e recuse esse token em qualquer outro endpoint do módulo.
- **Dados de todos os tenants:** o backup é de plataforma — o export inclui todas as linhas (todas as colunas
  `tenant_id`), sem filtro do `TenantContext`; o import restaura cada linha com o `tenant_id` original.
- **`dryRun=true`** valida e carrega numa transação desfeita; **`dryRun=false`** substitui tudo numa transação.
  A importação precisa ser **idempotente** (restaurar duas vezes = mesmo resultado).
- **Versão de schema:** grave a versão Flyway no conteúdo e recuse (`422`) dados de schema **mais novo** que o seu.
- **Streaming:** não carregue o arquivo inteiro na memória. Nunca logue conteúdo de linhas.

### 9.3 Implementação de referência (Spring Boot)

**Com o SDK (recomendado):** o template [`templates/module`](../templates/module/README.md) já vem com o contrato
pronto — `backup/TaskBackup.java` (export/import NDJSON da tabela `task` via JDBC, todos os tenants, cabeçalho com a
versão Flyway, `422` para schema mais novo, dump de outro módulo ou linha inválida; dry-run com rollback) e
`backup/TaskBackupController.java`, que valida o token com uma linha:

```java
@GetMapping("/export")
public void export(@AuthenticationPrincipal Jwt jwt, HttpServletResponse response) throws IOException {
    BackupServiceToken.require(jwt, manifest, BackupServiceToken.SCOPE_EXPORT); // svc + scope + aud module:<key>
    response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
    backup.export(response.getOutputStream());
}
```

`BackupServiceToken.require` lança `AccessDeniedException` (→ `403`) para token de usuário (inclusive root), escopo
errado ou token de outro módulo. Nos testes, `OlympusTestTokens.serviceToken("crm", BackupServiceToken.SCOPE_IMPORT)`
gera o token de serviço para o MockMvc. Ao criar novas tabelas, acrescente-as no `TaskBackup` (pais antes dos filhos).

**Sem o SDK:** o `olympus-common` já traz o motor usado pelos serviços da plataforma (`ServiceBackupEngine`, `JdbcBackupDatabase`,
`DumpWriter`/`DumpReader`). Um módulo pode reaproveitá-lo assim (adapte a validação do token ao seu `JwtDecoder`):

```java
@RestController
@RequestMapping("/internal/olympus/backup")
@PreAuthorize("isAuthenticated()") // satisfaz o EndpointPermissionVerifier do SDK; a checagem real é requireServiceToken
class ModuleBackupController {

    private final ServiceBackupEngine engine; // BackupTables.of("crm", "customer", "customer_note")
    private final JwtDecoder jwt;

    @GetMapping(produces = "application/octet-stream", path = "/export")
    ResponseEntity<StreamingResponseBody> export(@RequestHeader("Authorization") String auth) {
        requireServiceToken(auth, "backup:export");
        return ResponseEntity.ok(out -> engine.export(out));
    }

    @PostMapping(path = "/import", consumes = "application/octet-stream")
    ServiceImportReport importDump(@RequestHeader("Authorization") String auth,
            @RequestParam(defaultValue = "true") boolean dryRun, InputStream body) {
        requireServiceToken(auth, "backup:import");
        return engine.importDump(body, dryRun);
    }

    private void requireServiceToken(String header, String scope) {
        Jwt token = jwt.decode(header.replaceFirst("^Bearer ", ""));
        if (!"olympus-backup".equals(token.getClaimAsString("svc"))
                || !scope.equals(token.getClaimAsString("scope"))
                || !token.getAudience().contains("module:crm")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
```

Com o `olympus-module-sdk`, esses caminhos já exigem um JWT válido (assinatura via JWKS, `iss`, `exp`): o token de
serviço chega como um principal autenticado **sem permissões** e sem `root`, então o controller só precisa conferir
`svc`, `scope` e `aud`. **Não** declare esses caminhos em `publicPaths`. Como o token não tem permissões,
`@RequiresPermission` não serve aqui: use `@PreAuthorize` (aceito pelo `EndpointPermissionVerifier` no startup) e a
checagem explícita do token. O export/import lê e grava via JDBC (sem o
filtro de tenant do Hibernate), por isso inclui todos os tenants.

### 9.4 Módulos sem o contrato: `pg_dump`

Faça backup do banco do módulo separadamente. Exemplo pronto (CronJob + upload S3 e o equivalente em Docker
Compose): [`k8s/examples/module-pgdump-cronjob.yaml`](../k8s/examples/module-pgdump-cronjob.yaml).

```bash
# Docker Compose do módulo (rede privada do módulo)
docker compose exec -T db pg_dump -U "$DB_USER" -Fc "$DB_NAME" > crm-$(date +%F).dump
# restaurar na instância nova
docker compose exec -T db pg_restore -U "$DB_USER" -d "$DB_NAME" --clean --if-exists < crm-2026-11-21.dump
```

---

## 10. Configuração

Variáveis do **core-service** (ver também [`configuration.md`](configuration.md)):

| Variável | Padrão | Descrição |
| --- | --- | --- |
| `OLYMPUS_BACKUPS_DIR` | `./data/backups` (`/data/backups` no container) | Raiz do volume; o core cria dentro dela `backups/` (arquivos), `uploads/` e `work/` (área temporária). Precisa ter escrita para o uid 1000; sem isso só backup/restore ficam desligados (seção 11). **Não** pode ficar dentro de `OLYMPUS_FILES_DIR` |
| `OLYMPUS_AUTH_URL` / `OLYMPUS_REGISTRY_URL` / `OLYMPUS_GATEWAY_URL` | `http://localhost:8081/8082/8080` | Endereços internos usados pela orquestração |
| `OLYMPUS_BACKUP_MAX_UPLOAD` | `2GB` | Tamanho máximo do arquivo enviado (alinhe com o nginx `client_max_body_size` e o Ingress `olympus-backups`) |
| `OLYMPUS_BACKUP_MAX_EXTRACTED` | `20GB` | Limite do conteúdo descompactado (proteção contra zip bomb) |
| `OLYMPUS_BACKUP_RETENTION_COUNT` / `_DAYS` | `10` / `30` | Retenção local |
| `OLYMPUS_BACKUP_MIN_PASSWORD` | `12` | Tamanho mínimo da senha de criptografia |

Outras propriedades (`application.yml`, prefixo `olympus.backup`): `max-entries` (1.000.000), `max-module-size`
(5GB), `pbkdf2-iterations` (600000), `jobs-per-hour` (30), `connect-timeout` (10s), `service-timeout` (30m),
`module-timeout` (10m), `upload-ttl` (24h — uploads não usados são apagados), `ticket-ttl` (2m),
`housekeeping-interval` (PT1H).

**Gateway:** `OLYMPUS_GATEWAY_RESPONSE_TIMEOUT` (padrão `120s`) é o tempo máximo **sem receber bytes** de uma
resposta; não limita a duração de um download/upload em streaming.

**Proxies:** o nginx do frontend tem `location /api/core/backups` com `client_max_body_size 2048m`, timeouts de 1 h
e sem buffering; no Kubernetes o Ingress dedicado `olympus-backups` aplica os mesmos limites **só** nesse caminho.

**Disco:** reserve no volume de backups pelo menos **2× o maior backup** (o restore extrai o arquivo antes de
aplicar) + a retenção local.

---

## 11. Códigos de erro e troubleshooting

Erros da API vêm em `problem+json` com a propriedade `code`:

| `code` | HTTP | Significado | O que fazer |
| --- | --- | --- | --- |
| `PASSWORD_REQUIRED` | 422 | arquivo cifrado sem senha | informe a senha |
| `WRONG_PASSWORD` | 422 | senha incorreta | confira a senha no cofre |
| `CORRUPTED` | 422 | não é um backup Olympus, zip truncado, manifest ausente/ilegível ou entrada faltando | baixe o arquivo de novo e compare o tamanho |
| `CHECKSUM_MISMATCH` | 422 | alguma entrada foi alterada ou há entrada não listada | arquivo adulterado/corrompido: use outro backup |
| `UNSUPPORTED_FORMAT` | 422 | versão de formato desconhecida | atualize a plataforma |
| `SCHEMA_TOO_NEW` | 422 | o backup veio de uma versão **mais nova** da plataforma | suba a mesma versão (ou mais nova) e restaure de novo |
| `UNSAFE_ENTRY` | 422 | nome de entrada perigoso (zip-slip) | arquivo malicioso: descarte |
| `INVALID_DUMP` | 422 | um dump de serviço inválido ou recusado pelo banco | veja o relatório (a transação foi desfeita) |
| `TOO_LARGE` | 413 | acima do limite de upload/extração/módulo | ajuste os limites (seção 10) |
| `BUSY` | 409 | já existe um job rodando | aguarde o job atual |
| — | 429 | muitos jobs na última hora | aguarde |
| `SERVICE_UNAVAILABLE` | 502 | auth/registry inacessível | confira os pods/containers e rode de novo |
| `STORAGE_UNAVAILABLE` | 503 | o diretório de backups (`OLYMPUS_BACKUPS_DIR`) não existe/não pode ser criado ou não tem escrita para o usuário do serviço | veja "Diretório de backups sem permissão" abaixo |
| `INTERNAL` | 500 | falha inesperada (ex.: disco cheio) | veja o log do core-service |

Situações comuns:

- **Diretório de backups sem permissão** (log `Backup/restore DISABLED: cannot prepare the backup directory ...`,
  aviso laranja "Backup e restauração desativados" na tela, `backupStorage` = `DEGRADED` em `/actuator/health`):
  o core-service **sobe normalmente** (login, usuários, arquivos etc. continuam funcionando); só backup/restauração
  ficam desligados (`503 STORAGE_UNAVAILABLE`). O readiness/liveness não muda, então o container/pod não reinicia.
  O core tenta preparar o diretório de novo a cada requisição de backup, então depois de corrigir a permissão
  **não precisa reiniciar**. O processo roda como `olympus` (uid/gid 1000):
  - **Docker Compose:** a imagem cria `/data/files` e `/data/backups` com dono `olympus`, e um volume nomeado
    **vazio** herda esse dono na primeira montagem. Um volume criado por uma imagem antiga (sem `/data/backups`)
    fica com dono `root`. Para corrigir sem apagar o volume, rode
    `docker run --rm -v olympus_backups:/data/backups alpine chown -R 1000:1000 /data/backups`. Se ele não tiver
    backups que você queira manter, recrie: `docker compose stop core-service && docker compose rm -f core-service
    && docker volume rm olympus_backups && docker compose up -d --build --remove-orphans`.
  - **Kubernetes:** mantenha `securityContext.fsGroup: 1000` no pod do core-service (já está em
    `k8s/base/core-service.yaml`). Para volumes que ignoram `fsGroup` (hostPath e alguns NFS), ajuste o dono no
    servidor de arquivos ou use um initContainer com `chown 1000:1000`.
- **Layout do diretório:** `OLYMPUS_BACKUPS_DIR` é a **raiz** do volume, e o core cria dentro dela `backups/`
  (arquivos `.zip`/`.zip.enc` e sidecars `.json`), `uploads/` (arquivos enviados aguardando restore) e `work/`
  (extração temporária). Por isso o caminho `/data/backups/backups` nos logs é esperado. Uma raiz que se sobrepõe a
  `OLYMPUS_FILES_DIR` continua impedindo o startup (é erro de configuração, e a mensagem mostra os dois caminhos).

- **Restore parou no meio** (ex.: registry caiu): a mensagem diz quais componentes já foram restaurados. Corrija a
  causa e **rode o restore de novo** — é idempotente.
- **Aviso "OLYMPUS_ENCRYPTION_KEY differs"**: configure a chave original e reinicie o auth-service, ou redigite as
  senhas SMTP dos tenants.
- **Upload falha com 413 antes de chegar ao core**: o limite do nginx/Ingress está menor que o arquivo.
- **Módulo "não alcançável" no restore**: suba o módulo e repita o restore.

---

## 12. Limitações e fora do escopo

- **Backup/restore por tenant**: fora do escopo. O arquivo contém todos os tenants e o restore substitui a plataforma
  inteira. Para recuperar dados de um único tenant, restaure numa stack descartável e copie o que precisar.
- **Point-in-time recovery / backup contínuo (WAL)**: não coberto; o backup é uma foto lógica. Para RPO de minutos,
  use o recurso do Postgres gerenciado (snapshots/PITR) **além** deste backup.
- **Consistência entre bancos**: cada banco é exportado numa transação consistente, mas os três não são congelados
  no mesmo instante. Gere backups em horário de baixo uso.
- **Bancos de módulos sem contrato**, **segredos** e **configuração do cluster** (manifests, Ingress, certificados)
  não entram no arquivo.
- **Histórico de jobs** fica em memória (some num restart); os arquivos de backup não.
- **Tamanho**: pensado para bases pequenas e médias (até alguns GB por arquivo). Acima disso, prefira snapshots do
  Postgres gerenciado e use este recurso para portabilidade.
- **Mesma versão ou mais nova**: restaurar exige schema igual ou mais novo na instância de destino; *downgrade* não
  é suportado.
