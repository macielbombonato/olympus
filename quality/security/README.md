# Segurança Build-time e SAST (`quality/security/`)

Varreduras executadas sobre código-fonte, dependências, Dockerfiles, Kubernetes e imagens Docker — sem exigir que a pilha Olympus esteja rodando.

## Orquestrador principal

```bash
quality/security/build-time.sh                            # apenas checks rápidos (padrão)
quality/security/build-time.sh --heavy                    # rápidos + pesados
quality/security/build-time.sh --heavy-only --build-images # constrói imagens e roda os pesados
quality/security/build-time.sh --only semgrep,kube-linter # executa scanners específicos
quality/security/build-time.sh --skip trivy-image         # pula um scanner específico
```

| Script | Camada | Ferramenta | O que verifica |
| --- | --- | --- | --- |
| `scan-secrets.sh` | Fast | Gitleaks | Segredos no histórico Git (`GITLEAKS_MODE=dir` varre também arquivos locais não rastreados) |
| `scan-sast.sh` | Fast | Semgrep | Regras padrão + `config/semgrep-olympus.yml` (SQL nativo sem tenant, `permitAll`, token em `localStorage`) |
| `scan-npm-audit.sh` | Fast | `npm audit` | Dependências de produção do `frontend/` |
| `scan-dockerfiles.sh` | Fast | Hadolint | Boas práticas e segurança em todos os `Dockerfile` |
| `scan-iac.sh` | Fast | Trivy config + `jq` + `kubectl` | Manifestos `k8s/base`, `k8s/components`, `k8s/examples`, `templates/module/k8s`, Dockerfiles, overlays **somente renderizados** (`kubectl kustomize`) e políticas Compose (proíbe porta `8080` no host, `privileged`, `docker.sock`, DBs em `0.0.0.0`, tags `:latest`) |
| `scan-kube-linter.sh` | Fast | kube-linter | Validação de boas práticas Kubernetes nos overlays renderizados (sem validação de schema, ver abaixo) |
| `scan-dependency-check.sh` | Heavy | OWASP Dependency-Check | CVEs em dependências Maven (CVSS ≥ 7; exporte `NVD_API_KEY` para cache rápido) |
| `scan-spotbugs.sh` | Heavy | SpotBugs + FindSecBugs | Vulnerabilidades estáticas em bytecode Java (`SECURITY`, `MALICIOUS_CODE`) |
| `scan-images.sh` | Heavy | Trivy image | Vulnerabilidades e segredos embutidos nas imagens `olympus/*` |
| `sbom.sh` | Heavy | CycloneDX + Syft | Geração de SBOMs em `quality/reports/sbom/*.cdx.json` |

## Kubernetes: overlays renderizados e kube-linter

- **Overlays só renderizados (`scan-iac.sh`).** Os arquivos de `k8s/overlays/*` são patches (strategic-merge/JSON 6902) — Deployments parciais sem o `securityContext` da base. O Trivy avaliando esses arquivos crus como manifestos completos gera falsos positivos (`KSV-0014`, `KSV-0118`). Por isso o scan do repositório **sempre** usa `--skip-dirs k8s/overlays`, e cada overlay (mais `templates/module/k8s`) é renderizado com `kubectl kustomize` (segredos gitignored substituídos pelos `*.example`/placeholders) e avaliado como será aplicado. `kubectl` é obrigatório quando o Trivy roda: sem ele, ou se um render falhar, o check termina com erro, nunca pula em silêncio (o runner `ubuntu-24.04` já traz `kubectl`).
- **`schema-validation` excluído (`config/kube-linter.yaml`).** Esse check (kubeconform) baixa JSON schemas de `raw.githubusercontent.com` durante o lint; a imagem `stackrox/kube-linter` não valida a cadeia TLS no runner (`x509: certificate signed by unknown authority`), e todos os objetos viravam erro da ferramenta. Não é um controle de segurança: os manifestos já são interpretados pelo `kubectl kustomize` e pelo Trivy, e todos os demais checks (incluindo `no-read-only-root-fs`, `run-as-non-root`, `privileged-ports`) seguem ativos. A sintaxe é a lista `checks.exclude` do kube-linter (v0.8.x).
- **Saída truncada sem quebrar o check.** Os scripts listam no máximo N achados com `head_lines N` (`quality/lib/common.sh`), que lê a entrada até o fim; `jq … | head -N` com `set -o pipefail` abortava o script com `jq: error: writing output failed: Broken pipe` (exit 2) antes de contar os achados.

## EDR corporativo / CrowdStrike

Caso o antivírus/EDR da sua estação bloqueie o container `aquasec/trivy`, execute:

```bash
IAC_SKIP_TRIVY=1 quality/security/build-time.sh
```

A validação das regras de Docker Compose (`jq`) permanece ativa localmente e o Trivy completo roda normalmente nos runners do GitHub Actions.

## Hook `pre-commit` (Gitleaks) e perfis Maven

```bash
quality/security/hooks/install-hooks.sh       # instala pre-commit no .git/hooks/
mvn -Psecurity verify                         # SpotBugs/FindSecBugs + Dependency-Check sem Docker
mvn -Pquality verify                          # Checkstyle (quality/checkstyle/checkstyle.xml)
```

Relatórios gerados ficam em `quality/reports/` (gitignored). Triagem e supressões documentadas ficam em `quality/security/config/`.
