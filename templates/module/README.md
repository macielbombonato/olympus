<!-- template-only -->
> **Este diretório é o molde (`templates/module`).** Não o edite para criar um negócio real aqui: gere um repositório independente com `./scripts/new-module.sh ../olympus-<nome> <key> [porta]`. O bloco entre estes comentários é removido automaticamente na geração.
<!-- /template-only -->

# Olympus Module — Example (`example-module`)

Módulo independente de exemplo da plataforma Olympus (Java 21 + Spring Boot 3.5 + PostgreSQL exclusivo com Flyway + `olympus-module-sdk`).

## Arquitetura do módulo

```mermaid
flowchart LR
  GW["Olympus Gateway<br/>(:8088 -> /api/modules/example/**)"]
  AUTH["auth-service<br/>(JWKS + /me)"]
  APP["example-module<br/>(sem porta no host)"]
  DB[("example-db<br/>PostgreSQL privado")]

  GW -->|"HTTP interno (olympus-net)"| APP
  APP -->|"valida JWT RS256 / PlatformClient"| AUTH
  APP <-->|"rede interna example-private"| DB
```

## Pré-requisitos

1. Plataforma Olympus rodando via Docker Compose na raiz do repositório `olympus` (cria a rede externa `olympus-net` e sobe `auth-service`, `registry-service`, `core-service`, `gateway`, `frontend`).
2. Token GitHub com escopo **`read:packages`** para baixar `net.bombonato.olympus:olympus-module-sdk` do GitHub Packages (padrão: versão `latest`).

## Arquivos que você precisa criar/configurar

| Arquivo a criar | Comando exato | O que preencher | Gitignored? | Para que serve |
| --- | --- | --- | --- | --- |
| `.env` | `cp .env.example .env` | `DB_PASSWORD`, `GITHUB_TOKEN` (PAT `read:packages`) ou `MAVEN_SETTINGS_FILE` | Sim | Build Docker, banco PostgreSQL do módulo e registro |
| `~/.m2/settings.xml` (opcional para `mvn` fora do Docker) | — | Server `id=github` com usuário GitHub + PAT `read:packages` | Fora do repo | Rodar `mvn verify` na máquina local |
| `quality/security/runtime/.env` | `cp quality/security/runtime/.env.example quality/security/runtime/.env` | `OLYMPUS_SCAN_USER`, `OLYMPUS_SCAN_PASSWORD`, `MODULE_SMOKE_PATH` | Sim | Testes DAST / runtime pelo gateway |
| `quality/sonarqube/.env` | `cp quality/sonarqube/.env.example quality/sonarqube/.env` | `SONAR_ADMIN_PASSWORD`, `SONAR_HOST_PORT` (padrão `9010`) | Sim | SonarQube opcional do módulo |

## Subir com Docker (padrão)

```bash
cp .env.example .env
# Edite .env preenchendo GITHUB_TOKEN (ou MAVEN_SETTINGS_FILE) e DB_PASSWORD
docker compose up -d --build
docker compose logs -f example-module
```

> Para fixar uma versão específica do SDK em vez de `latest`, defina `OLYMPUS_SDK_VERSION=1.0.0` no `.env` ou altere `<olympus.sdk.version>` no `pom.xml`.

Ao subir, o módulo registra no log a URL interna de cadastro:

```text
Register in Olympus with base URL: http://example-module:8090
```

Cadastre essa URL no Olympus em **Módulos → Registrar módulo**, dê as permissões (`EXAMPLE_*`) ao seu grupo/usuário (o `rootuser` já enxerga tudo) e recarregue a página.

O manifest declara `.backup()`, então os dados do módulo entram no backup da plataforma (**Administração →
Configurações → Backup e restauração**; o card **Módulos** mostra o módulo como incluído). O log de startup confirma
com a linha `Platform backup: /internal/olympus/backup/export | /internal/olympus/backup/import`. Detalhes:
[`docs/backup-restore.md` §9](https://github.com/macielbombonato/olympus/blob/main/docs/backup-restore.md#9-contrato-de-backup-para-módulos).

## Qualidade, Testes e Segurança

```bash
# 1. Testes unitários/integração + Flyway H2 + gate JaCoCo (>=90% linhas / >=80% branches) + segurança rápida
scripts/verify.sh

# 2. Apenas checks pesados (Dependency-Check, OSV, SpotBugs/FindSecBugs, Trivy imagem, SBOM)
quality/security/build-time.sh --heavy-only

# 3. Runtime / DAST via gateway (exige módulo rodando e registrado na UI)
cp quality/security/runtime/.env.example quality/security/runtime/.env
quality/security/runtime/run.sh

# 4. SonarQube próprio opcional (porta configurável em quality/sonarqube/.env)
cp quality/sonarqube/.env.example quality/sonarqube/.env
docker compose -f quality/sonarqube/docker-compose.yml up -d
quality/sonarqube/bootstrap.sh
quality/sonarqube/analyze.sh
```

> Se o antivírus/EDR corporativo bloquear `aquasec/trivy`, use `IAC_SKIP_TRIVY=1 quality/security/build-time.sh`.

## Estrutura de pastas

| Caminho | Função |
| --- | --- |
| `src/main/java/.../manifest/` | `ModuleManifestProvider` (`/.well-known/module-manifest`) |
| `src/main/java/.../security/` | Constantes de permissão (`EXAMPLE_*`) |
| `src/main/java/.../task/` | Entidade `TenantScopedEntity`, serviço com `ModuleAuditRecorder`, controller com `@RequiresPermission` |
| `src/main/java/.../backup/` | Contrato de backup da plataforma (`TaskBackup` + `TaskBackupController`): export/import NDJSON de todos os tenants, aceitando só o token de serviço (`BackupServiceToken`). Inclua aqui toda tabela nova |
| `src/main/resources/db/migration/` | Migrations Flyway exclusivas do módulo |
| `src/main/resources/static/ui/` | Interface web servida no `<iframe>` do Olympus via `/api/modules/example/ui/index.html` |
| `quality/` | Gates JaCoCo/Checkstyle, segurança build-time/runtime e SonarQube opcional |
| `scripts/` | `verify.sh`, `security-check.sh`, `lint-shell.sh` |
| `k8s/` | Manifestos Kubernetes (StatefulSet Postgres + NetworkPolicy + Deployment). Guia GKE: [`docs/deploy-modules-k8s.md`](https://github.com/macielbombonato/olympus/blob/main/docs/deploy-modules-k8s.md). Em VM com Docker Compose (sem Kubernetes): [`docs/deploy-gcp-docker.md`](https://github.com/macielbombonato/olympus/blob/main/docs/deploy-gcp-docker.md) |
| `.github/workflows/module-ci.yml` | Pipeline CI completo (`fast`, `heavy`, `sonar`) |

Para desenvolvimento direto na porta do host (apenas debug local):

```bash
docker compose -f docker-compose.yml -f docker-compose.debug.yml up -d
```
