# ADR 0012 — Backup e restauração lógicos da plataforma orquestrados pelo `core-service`

- Status: aceito
- Relacionadas: [ADR 0005](0005-tokens-and-key-management.md) (tokens e chaves), [ADR 0006](0006-database-per-service.md)
  (banco por serviço), [ADR 0009](0009-module-sdk-db-per-module-tenant-isolation.md) (banco por módulo)
- Guia de uso e operação: [`docs/backup-restore.md`](../backup-restore.md)

## Contexto

A plataforma vai rodar num cluster Kubernetes **destruído a cada 90 dias**. Volumes e bancos somem junto. É preciso
uma forma simples, operável por um administrador pela UI, de **baixar** periodicamente todos os dados e **subir** a
última versão numa instância nova — sem acesso direto ao Postgres (que pode nem ficar exposto) e sem violar o
isolamento "um banco por serviço" (ADR 0006). Os módulos são repositórios independentes com bancos próprios (ADR 0009).

Requisitos: arquivo único e portátil; criptografia opcional; validação completa antes de alterar qualquer coisa;
restore idempotente e funcionando numa instância recém-criada; módulos opcionais (um módulo com problema não pode
derrubar o backup); upload/download de GBs sem estourar memória ou timeouts.

## Alternativas avaliadas

| Opção | Prós | Contras | Decisão |
| --- | --- | --- | --- |
| **1. `pg_dump`/`pg_restore` por banco (CronJob/sidecar)** | ferramenta padrão, rápida, cobre tudo do banco | precisa de acesso de rede/credencial a todos os bancos; restaura `flyway_schema_history`, sessões e a chave JWT; não roda pela UI; versão do cliente precisa casar com a do servidor; sem checagem de compatibilidade de schema | Rejeitada como mecanismo principal; documentada para módulos sem contrato |
| **2. Snapshots de volume / backup do Postgres gerenciado (PITR)** | RPO baixo, sem código | depende do provedor; não é portátil entre clusters/provedores; não inclui o volume de arquivos de forma coordenada; não roda pela UI | Recomendada como **complemento** quando disponível |
| **3. Cada serviço exporta o próprio banco (dump lógico NDJSON via JDBC) e o `core-service` orquestra e empacota num `.zip`** | respeita o banco por serviço; allowlist explícita (decide o que entra: sem sessões/chaves); valida schema por serviço; streaming ponta a ponta; restore transacional por banco e idempotente; roda pela UI e por CronJob | código próprio para manter; foto lógica (sem PITR); bancos não congelados no mesmo instante | **Escolhida** |

## Decisão

1. **Orquestração no `core-service`**, que já guarda arquivos enviados. auth e registry expõem
   `/internal/backup/{info,export,import}` (`X-Internal-Key`, bloqueados no gateway); o core usa o mesmo motor
   in-process. O motor fica no `olympus-common` (`ServiceBackupEngine`, `JdbcBackupDatabase`, `DumpWriter/Reader`).
2. **Dump NDJSON por serviço**, tabela por tabela em **allowlist** (ordem pais → filhos), valores como texto
   (`CAST(col AS text)`) e importados com `CAST(? AS tipo)` parametrizado, numa transação `REPEATABLE READ`
   somente-leitura na exportação e numa transação única por banco na importação (`DELETE` reverso, `INSERT` em lotes,
   `setval`). Dry-run = mesma transação com rollback.
3. **Arquivo `.zip`** com `manifest.json` (versão de formato, versão da plataforma, versão Flyway de cada serviço,
   módulos incluídos/ignorados, tamanho e SHA-256 de cada entrada). **Criptografia opcional** do zip inteiro:
   AES-256-GCM segmentado (1 MiB, último segmento marcado) com chave PBKDF2-HMAC-SHA256 (600k iterações).
4. **Restore seguro:** extrair com proteção contra zip-slip/zip bomb → conferir checksums e entradas → schema da
   instância **igual ou mais novo** que o do backup → dry-run de todos os serviços → só então auth → registry → core,
   arquivos, módulos, refresh das rotas do gateway e health-check dos módulos. Confirmação digitada: na UI, a frase `RESTAURAR BACKUP` (`RESTORE BACKUP` em
   inglês, comparação estrita); na API, `confirmation: "RESTORE"`.
5. **Fora do arquivo de propósito:** `refresh_token`/`password_reset_token` (todos logam de novo),
   `signing_key` (quem tiver o arquivo não pode forjar tokens; produção usa `OLYMPUS_JWT_PRIVATE_KEY` estável pelo
   Secret) e `flyway_schema_history`. Da `OLYMPUS_ENCRYPTION_KEY` vai só uma impressão digital, para avisar quando a
   chave da instância nova for diferente.
6. **Contrato opcional para módulos:** capability `backup` no manifest; core pede ao auth um **token de serviço**
   (`aud` `module:<key>`, `svc`, `scope` `backup:export|import`, sem permissões, 15 min) e chama os caminhos
   `/internal/...` do módulo direto na `baseUrl`. Falha ou ausência de suporte vira **aviso**, nunca erro. Serviços da
   plataforma e gateway recusam tokens com `svc`.
7. **Permissões dedicadas** `BACKUP_EXPORT` e `BACKUP_IMPORT`, de nível de plataforma (não concedidas
   automaticamente; root tem acesso). Backup é **de plataforma** (todos os tenants); por tenant fica fora do escopo.
8. **Operação:** jobs assíncronos com progresso (um por vez, limite por usuário/hora), download por ticket de uso
   único (streaming nativo do navegador), upload como corpo bruto em streaming com limite, retenção local, auditoria,
   endpoint interno síncrono para CronJob, Ingress dedicado com limites altos **só** em `/api/core/backups`.

## Consequências

- ✅ Um administrador recupera a plataforma num cluster novo pela UI, com validação completa antes de qualquer escrita.
- ✅ O isolamento por serviço continua: nenhum serviço lê o banco de outro; o arquivo não carrega segredos utilizáveis.
- ✅ Restore idempotente: uma falha no meio é resolvida rodando de novo.
- ⚠️ Toda migration que cria tabela de negócio precisa entrar na allowlist do serviço (e tabelas de sessão/segredo
  ficar fora); colunas novas entram automaticamente.
- ⚠️ Foto lógica sem PITR e sem congelamento simultâneo dos três bancos; para RPO baixo, combine com snapshots do
  Postgres gerenciado.
- ⚠️ Módulos sem o contrato precisam de `pg_dump` próprio; a UI mostra quais são.
- ⚠️ O histórico de jobs fica em memória; os arquivos e metadados ficam no volume `/data/backups` (que também some com
  o cluster — o arquivo precisa ser levado para fora: download manual ou CronJob para S3/GCS/Azure).
