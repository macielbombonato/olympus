# ADR 0010 — Gates de qualidade, SonarQube e varreduras de segurança

- **Status:** aceita

## Contexto

O Olympus serve de base para múltiplos serviços e módulos independentes (frequentemente desenvolvidos com apoio de agentes de IA). Era indispensável impor gates mensuráveis de cobertura, análise estática e segurança executáveis localmente em Docker (para ambientes que restringem SaaS externos).

## Decisão

### 1. Cobertura como gate obrigatório de build

- **Backend (`pom.xml` raiz, `olympus-module-sdk` e `templates/module`):** `mvn verify` executa o JaCoCo e falha o build abaixo de **90% de linhas** e **80% de branches** (`coverage.line.minimum`, `coverage.branch.minimum`), com relatório agregado em `coverage/`. Exclusões mínimas: `*Application` e `*Properties`.
- **Frontend (`frontend/`):** Vitest com `@vitest/coverage-v8` exigindo 90% linhas/statements/funções e 80% branches + teste de paridade i18n `en`/`pt-BR`.

### 2. SonarQube local e opcional

- `quality/sonarqube/` sobe SonarQube Community + Postgres isolados em rede própria (`olympus-sonar`) e `127.0.0.1:${SONAR_HOST_PORT:-9000}` (configurável em `.env`, ex.: `9001`).
- `bootstrap.sh` e `analyze.sh` configuram token, projetos e Quality Gate `Olympus` (≥90% cobertura). Módulos gerados já trazem seu próprio `quality/sonarqube/` opcional (porta padrão `9010`).

### 3. Segurança em três camadas (plataforma e template de módulo)

| Camada | Ferramentas | Padrão |
| --- | --- | --- |
| Build-time rápida | Gitleaks, Semgrep (+ regras Olympus), `npm audit`, Hadolint, Trivy config/IaC + políticas Compose, kube-linter | Ligada em `scripts/verify.sh` e PRs no CI |
| Build-time pesada | OWASP Dependency-Check (CVSS ≥ 7), OSV-Scanner (nos módulos), SpotBugs + FindSecBugs, Trivy imagens, SBOM CycloneDX | Opt-in (`--heavy`, CI semanal) |
| Run-time / DAST | `headers-check.sh`, `api-smoke.sh` (401/403 e isolamento entre tenants), `containers.sh`, ZAP, Nuclei, Nikto; `ffuf`/`sqlmap` só com `--pentest --i-own-this-target` | Manual contra o stack local |

- Todos os módulos gerados por `scripts/new-module.sh` herdam dentro da própria pasta `quality/` essas mesmas camadas, scripts, gates JaCoCo 90%/80%, Checkstyle e workflow `.github/workflows/module-ci.yml`.
- Em estações corporativas onde EDR/CrowdStrike bloqueie o container `aquasec/trivy`, `IAC_SKIP_TRIVY=1` permite pular apenas o Trivy mantendo a validação de Compose e executando o Trivy completo no CI.

### 4. Hardening no código

- Gateway (`SecurityHeadersWebFilter`): `nosniff`, `Referrer-Policy`, `SAMEORIGIN`, `Permissions-Policy` e HSTS em `prod`.
- Nginx (`frontend/`): CSP + `frame-ancestors 'self'`.
- `auth-service` (`LoginAttemptLimiter`): 10 falhas em 5 min por usuário+IP → `429` + `Retry-After`.
- Actuator restrito a `health,info`; `/internal/**` bloqueado no gateway.

## Consequências

- Nenhum PR ou novo módulo passa com queda de cobertura ou segredo exposto.
- Versões de imagens/ferramentas são pinadas em `quality/versions.env` (sem `latest` em scanners).
