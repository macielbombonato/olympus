# Qualidade e segurança

Como executar todo o ferramental de qualidade de código e segurança localizado em [`quality/`](../quality/README.md). Tudo roda por padrão em containers Docker com imagens fixadas ([`quality/versions.env`](../quality/versions.env)); nenhum `pom.xml` de aplicação é alterado em runtime e as imagens finais de produção não carregam ferramentas de scan (a menos que você habilite o gate opcional de build).

---

## Regras de engajamento (uso ético e seguro)

- **Escaneie apenas o seu ambiente local controlado** (`docker compose up` na sua máquina ou ambiente de testes próprio). `quality/security/runtime/run.sh --full` e `--pentest` enviam cargas reais de ataque e bloqueiam automaticamente qualquer alvo diferente de `localhost`, `127.0.0.1`, `host.docker.internal` ou os nomes internos `frontend`/`gateway`.
- `--pentest` exige obrigatoriamente a flag `--i-own-this-target` e nunca permite sobrescrita para alvos remotos.
- `api-smoke.sh` (parte do `--baseline`) cria temporariamente um tenant descartável, um arquivo privado e um campo customizado, removendo o tenant ao final — execute apenas contra bancos de desenvolvimento/teste.
- Segredos vêm somente de variáveis de ambiente ou arquivos `.env` gitignored; os `.env.example` contêm apenas valores de desenvolvimento rejeitados quando `SPRING_PROFILES_ACTIVE=prod`.

---

## O que roda por padrão

| Verificação | Padrão | Como ativar / pular |
| --- | --- | --- |
| Build-time rápida (Gitleaks, Semgrep, `npm audit`, Hadolint, IaC/Compose, kube-linter) | **Ligada** em `scripts/verify.sh` e em todo PR no CI | `SKIP_SECURITY=1 scripts/verify.sh` |
| Build-time pesada (Dependency-Check, SpotBugs + FindSecBugs, Trivy imagens, SBOM) | Desligada localmente (semanal no CI) | `--heavy` ou `OLYMPUS_SECURITY_HEAVY=true` |
| Gate no Docker build (`SECURITY_SCAN`) | **Desligado** (imagens idênticas) | `OLYMPUS_SECURITY_SCAN=true docker compose build` ou `scripts/build-secure.sh` |
| Run-time / DAST `--baseline` | Manual | `quality/security/runtime/run.sh` |
| Run-time `--full` / `--pentest` | Desligada | `--full` / `--pentest --i-own-this-target` |
| SonarQube | Desligada (exige servidor local) | `quality/sonarqube/*` (no CI, somente se `SONAR_TOKEN` e `SONAR_HOST_URL` existirem) |
| Hook `pre-commit` (Gitleaks no stage) | Não instalado por padrão | `quality/security/hooks/install-hooks.sh` (`--uninstall`) |

**Critério de falha:** todos os scanners falham por padrão em achados **HIGH ou CRITICAL** (`--severity` / `SEVERITY=CRITICAL|HIGH|MEDIUM|LOW`). Códigos de saída: `0` limpo, `1` achados no limiar ou acima, `2` ferramenta indisponível (Docker parado, sem rede etc.).

### Sem instalar nada além do Docker (quality runner)

Em máquinas sem Java/Node/Homebrew (ex.: Mac Intel antigo), [`quality/runner/`](../quality/runner/README.md) empacota todas as
ferramentas numa imagem multi-arch com versões de `quality/versions.env` e roda tudo com o repositório montado no mesmo caminho:

```bash
quality/runner/run.sh env-init && quality/runner/run.sh build
quality/runner/run.sh all                 # stack + SonarQube + bateria completa -> quality/reports/battery/*.html
quality/runner/run.sh security --heavy    # ou: verify, runtime --full, sonar, lint-shell, shell
```

O runner usa o `docker.sock` do hospedeiro (equivale a root na máquina — só no seu ambiente local); riscos, mitigações e
limitações (EDR → `BLOCKED`, desempenho no macOS, Windows só via WSL2) estão no README da pasta. Ele não é usado no CI.

---

## SonarQube local (porta configurável)

Se a porta `9000` estiver ocupada na sua máquina, ajuste **`SONAR_HOST_PORT`** em `quality/sonarqube/.env` (por exemplo, `SONAR_HOST_PORT=9001`). Tanto o `docker-compose.yml` quanto `bootstrap.sh` e `analyze.sh` leem essa variável automaticamente.

```bash
cp quality/sonarqube/.env.example quality/sonarqube/.env
# Edite quality/sonarqube/.env:
#   SONAR_ADMIN_PASSWORD=<senha forte>
#   SONAR_HOST_PORT=9001   # se 9000 já estiver em uso

docker compose -f quality/sonarqube/docker-compose.yml up -d
quality/sonarqube/bootstrap.sh                 # idempotente: senha, projetos, .token e gate 90%
quality/sonarqube/analyze.sh                   # analisa Java (olympus) + Frontend (olympus-frontend)
quality/sonarqube/analyze.sh --java-only --skip-build --wait
docker compose -f quality/sonarqube/docker-compose.yml down   # para o servidor mantendo volumes
```

- `bootstrap.sh` troca a senha padrão `admin/admin` por `SONAR_ADMIN_PASSWORD`, cria os projetos **`olympus`** e **`olympus-frontend`**, grava o token em `quality/sonarqube/.token` (gitignored, `chmod 600`) e configura o Quality Gate **Olympus**: cobertura ≥ **90%** (código novo e global), 0 novos bugs, 0 novas vulnerabilidades, 100% hotspots revisados e ≤ 3% duplicação em código novo.
- `analyze.sh` aceita `--module /caminho/para/modulo` para enviar módulos externos para o mesmo SonarQube (ou você pode usar o SonarQube próprio embutido dentro da pasta `quality/sonarqube/` do módulo).
- Em hosts Linux, o Elasticsearch interno do SonarQube exige `vm.max_map_count=524288` (Docker Desktop no macOS/Windows já atende).

---

## Verificações Build-time (sem stack rodando)

```bash
quality/security/build-time.sh                            # rápida (padrão)
quality/security/build-time.sh --heavy                    # rápida + pesada
quality/security/build-time.sh --heavy-only --build-images # gera imagens e roda só pesada
quality/security/build-time.sh --only semgrep,kube-linter
quality/security/build-time.sh --skip npm-audit --severity CRITICAL
NVD_API_KEY=... quality/security/build-time.sh --only dependency-check
GITLEAKS_MODE=dir quality/security/scan-secrets.sh        # árvore de trabalho + arquivos não rastreados
scripts/verify.sh                                         # mvn verify + frontend + build-time rápida
scripts/lint-shell.sh                                     # bash -n + ShellCheck nos *.sh
```

| Check | Ferramenta | Escopo |
| --- | --- | --- |
| `gitleaks` | Gitleaks | Histórico Git (`GITLEAKS_LOG_OPTS=origin/main..HEAD` em PRs) |
| `semgrep` | Semgrep | Regras padrão + [`config/semgrep-olympus.yml`](../quality/security/config/semgrep-olympus.yml) |
| `npm-audit` | npm | Dependências de produção do `frontend/` (`NPM_AUDIT_INCLUDE_DEV=true` inclui dev) |
| `hadolint` | Hadolint | Todos os `Dockerfile`, incluindo `templates/module/Dockerfile` |
| `iac` | Trivy config + `jq` + `kubectl` | Manifestos `k8s/` (os patches de `k8s/overlays` só renderizados, com `kubectl kustomize` obrigatório), `templates/module/k8s` e políticas Compose (proíbe `privileged`, `docker.sock`, porta `8080` no host, banco exposto em `0.0.0.0`, imagem sem tag pinada) |
| `kube-linter` | kube-linter | Overlays Kustomize renderizados e `templates/module/k8s` (check `schema-validation` excluído: depende de download de schemas; ver [`quality/security/README.md`](../quality/security/README.md#kubernetes-overlays-renderizados-e-kube-linter)) |
| `dependency-check` | OWASP Dependency-Check | Reactor Java (cache NVD em `~/.cache/olympus/dependency-check`; `NVD_API_KEY` acelera drasticamente) |
| `spotbugs` | SpotBugs + FindSecBugs | Categorias `SECURITY` / `MALICIOUS_CODE` |
| `trivy-image` | Trivy | Imagens locais `olympus/*` (CVEs + segredos embutidos) |
| `sbom` | CycloneDX + Syft | SBOMs em `quality/reports/sbom/*.cdx.json` (informativo) |

### Ambiente corporativo com antivírus/EDR (ex.: CrowdStrike)

Alguns agentes de segurança corporativos bloqueiam a execução do binário/container **`aquasec/trivy`** no Docker local. Quando isso ocorrer:

```bash
# Pula apenas o Trivy no scan de IaC, mantendo a validação de políticas do Docker Compose:
IAC_SKIP_TRIVY=1 quality/security/build-time.sh

# Para pular trivy-image em varredura pesada local:
quality/security/build-time.sh --heavy --skip trivy-image
```

No GitHub Actions ([`.github/workflows/quality-security.yml`](../.github/workflows/quality-security.yml)), o Trivy completo continua executando sem restrições de EDR local.

### Perfis Maven (sem Docker)

```bash
mvn -Psecurity verify                                   # SpotBugs/FindSecBugs + Dependency-Check
mvn -Psecurity verify -Ddependency-check.skip=true      # Apenas SpotBugs/FindSecBugs (offline)
mvn -Psecurity verify -Dsecurity.skip=true              # Pula plugins de segurança mantendo o perfil
mvn -Pquality verify                                    # Relatório Checkstyle (não falha o build)
```

---

## Cobertura de testes (JaCoCo & Vitest)

- **Java:** `mvn verify` exige **≥ 90% de linhas** e **≥ 80% de branches** em todos os módulos (`coverage.line.minimum` / `coverage.branch.minimum`). Exclusões mínimas: `*Application` e `*Properties`. Sumário em terminal: `quality/scripts/coverage-summary.sh`.
- **Frontend:** `cd frontend && npm run test:coverage` (Vitest + v8) exige **90% linhas / statements / funções** e **≥ 80% branches**, além de teste que garante paridade completa entre chaves i18n `en` e `pt-BR`.
- **Módulos gerados (`templates/module`):** já nascem configurados com o mesmo gate **90% linhas / 80% branches**.

---

## Hardening em código

| Componente | Proteção | Coberto por teste |
| --- | --- | --- |
| `gateway` (`SecurityHeadersWebFilter`) | `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `X-Frame-Options: SAMEORIGIN`, `Permissions-Policy` e HSTS em `prod`; nunca sobrescreve cabeçalho definido pelo módulo | `SecurityHeadersWebFilterTest` |
| `frontend` (nginx) | CSP com `frame-ancestors 'self'`, `SAMEORIGIN`, `nosniff`, `Referrer-Policy` | `runtime/headers-check.sh` |
| `auth-service` (`LoginAttemptLimiter`) | Limita a 10 falhas por usuário+IP em 5 min → `429` + `Retry-After` | `LoginAttemptLimiterBehaviourTest` |
| Todos os serviços | Actuator restrito a `health,info`; CORS sem wildcard `*`; `/internal/**` bloqueado no gateway | `RegistryActuatorExposureContractTest`, `runtime/api-smoke.sh` |

---

## Gate de build Docker (`SECURITY_SCAN`)

Tanto `docker/service.Dockerfile` quanto `frontend/Dockerfile` aceitam `SECURITY_SCAN` (`false` por padrão). Com `true`, o build falha se houver vulnerabilidade HIGH+:

```bash
OLYMPUS_SECURITY_SCAN=true docker compose build
scripts/build-secure.sh                  # passa NVD_API_KEY via BuildKit secret (nunca via ARG)
scripts/build-secure.sh --full gateway   # inclui SpotBugs + FindSecBugs
```

---

## Verificações Run-time / DAST (contra o stack local rodando)

```bash
docker compose up -d --build
cp quality/security/runtime/.env.example quality/security/runtime/.env
quality/security/runtime/run.sh                                  # --baseline (padrão)
quality/security/runtime/run.sh --full                           # + ZAP active scan
quality/security/runtime/run.sh --pentest --i-own-this-target    # + ffuf + sqlmap (apenas local)
```

| Nível | O que executa |
| --- | --- |
| `--baseline` | `headers` (CSP, CORS, HSTS, actuator) · `api-smoke` (`/internal` bloqueado mesmo com chave forjada, `alg=none` rejeitado, isolamento de tenant) · `containers` (hardening do Docker) · ZAP baseline autenticado via OpenAPI · Nuclei seguro · Nikto |
| `--full` | Tudo do baseline + varredura ativa do ZAP no gateway e SPA |
| `--pentest` | Tudo do `--full` + fuzzing `ffuf` e `sqlmap` |

---

## Leitura de relatórios e triagem

Todos os relatórios ficam em `quality/reports/` (gitignored): SARIF (Semgrep, SpotBugs, Dependency-Check), HTML, JSON e CycloneDX SBOM (`quality/reports/sbom/*.cdx.json`).

Quando um achado for falso positivo comprovado ou inatingível, registre uma supressão pontual com **motivo, revisor e data de expiração** em `quality/security/config/`:
- `dependency-check-suppressions.xml` (`until="YYYY-MM-DDZ"`)
- `trivyignore` (`CVE-... exp:YYYY-MM-DD`)
- `spotbugs-security-exclude.xml`
- `gitleaks.toml` (apenas defaults de dev rejeitados em produção)
- `hadolint.yaml` / `kube-linter.yaml`

---

## Detecção de ameaças em runtime (Falco — recomendação para Kubernetes)

Falco não vem acoplado ao Compose por exigir privilégios (`CAP_SYS_ADMIN`/`CAP_BPF`) incompatíveis com o hardening local. Em clusters Kubernetes, recomenda-se instalação via Helm (`driver.kind=modern_ebpf`) monitorando shell em container, escrita em `/etc` e chamadas à API do K8s a partir de pods Olympus.

---

## CI (`.github/workflows/quality-security.yml`)

- **Push / PR na `main`:** `mvn verify` (JaCoCo 90%/80%), testes/build do frontend e build-time rápida (Gitleaks limitado ao intervalo de commits do PR).
- **Semanal (segunda 06:00 UTC) e manual:** build-time pesada (Dependency-Check, SpotBugs, build + Trivy imagens, SBOM).
- **SonarQube:** executado automaticamente apenas quando os secrets `SONAR_TOKEN` e `SONAR_HOST_URL` estiverem configurados no repositório.
