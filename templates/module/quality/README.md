# Qualidade e Segurança do Módulo

Este diretório reproduz os mesmos padrões e gates de qualidade da plataforma Olympus para que o módulo seja validado de forma independente em desenvolvimento local e no CI.

## Mapa de camadas

```mermaid
flowchart LR
  DEV["scripts/verify.sh<br/>mvn verify (JaCoCo >=90% linhas / >=80% branches)<br/>+ build-time fast"]
  HV["quality/security/build-time.sh --heavy<br/>Dependency-Check · OSV · SpotBugs · Trivy imagem · SBOM"]
  SQ["quality/sonarqube/<br/>Compose próprio opcional (SONAR_HOST_PORT=9010)"]
  RT["quality/security/runtime/run.sh<br/>DAST via Gateway (:8088): headers · 401/403 · isolamento tenant · ZAP · Nuclei"]
  DEV --> HV
  DEV --> SQ
  RT -->|"relatórios"| REP[("quality/reports/")]
  HV --> REP
```

## Comandos principais

| Objetivo | Comando | Observação |
| --- | --- | --- |
| Testes + JaCoCo + segurança rápida | `scripts/verify.sh` | Gate obrigatório no CI |
| Apenas Maven + JaCoCo (sem Docker) | `SKIP_SECURITY=1 scripts/verify.sh` | Útil offline |
| Segurança rápida (Gitleaks, Semgrep, Hadolint, IaC, kube-linter) | `quality/security/build-time.sh` | `IAC_SKIP_TRIVY=1` se o EDR corporativo bloquear Trivy |
| Segurança pesada (Dependency-Check, OSV, SpotBugs, imagem, SBOM) | `quality/security/build-time.sh --heavy-only` | `NVD_API_KEY` acelera o Dependency-Check |
| Checkstyle informativo | `mvn -Pquality verify` | Gera `target/checkstyle-result.xml` |
| SpotBugs + Dependency-Check via Maven | `mvn -Psecurity verify` | `-Dsecurity.skip=true` pula |
| Lint dos scripts shell | `scripts/lint-shell.sh` | `bash -n` + `shellcheck` |
| DAST / Runtime via Gateway (`:8088`) | `quality/security/runtime/run.sh` | Requer módulo rodando e registrado no Olympus |
| SonarQube opcional do módulo | `cp quality/sonarqube/.env.example quality/sonarqube/.env` e `docker compose -f quality/sonarqube/docker-compose.yml up -d` | `bootstrap.sh` → `analyze.sh` |

## Arquivos `.env` locais (gitignored)

| Arquivo base | Destino | Quando criar |
| --- | --- | --- |
| `quality/security/runtime/.env.example` | `quality/security/runtime/.env` | Antes de rodar DAST (`headers`, `api-smoke`, `zap`, `nuclei`) |
| `quality/sonarqube/.env.example` | `quality/sonarqube/.env` | Antes de subir o SonarQube do módulo (`SONAR_HOST_PORT` configurável) |

## Ambiente corporativo / EDR (ex.: CrowdStrike)

Se a imagem `aquasec/trivy` for bloqueada pelo antivírus/EDR da máquina:

```bash
IAC_SKIP_TRIVY=1 quality/security/build-time.sh
```

A validação das políticas do `docker-compose.yml` continua rodando normalmente, e o Trivy completo roda no job `module-ci.yml` do GitHub Actions.
