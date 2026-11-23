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
| `scan-iac.sh` | Fast | Trivy config + `jq` | Manifestos `k8s/`, overlays renderizados (com `kubectl`, os patches de `k8s/overlays` só são avaliados renderizados), `templates/module/k8s` e políticas Compose (proíbe porta `8080` no host, `privileged`, `docker.sock`, DBs em `0.0.0.0`, tags `:latest`) |
| `scan-kube-linter.sh` | Fast | kube-linter | Validação de boas práticas Kubernetes nos overlays renderizados |
| `scan-dependency-check.sh` | Heavy | OWASP Dependency-Check | CVEs em dependências Maven (CVSS ≥ 7; exporte `NVD_API_KEY` para cache rápido) |
| `scan-spotbugs.sh` | Heavy | SpotBugs + FindSecBugs | Vulnerabilidades estáticas em bytecode Java (`SECURITY`, `MALICIOUS_CODE`) |
| `scan-images.sh` | Heavy | Trivy image | Vulnerabilidades e segredos embutidos nas imagens `olympus/*` |
| `sbom.sh` | Heavy | CycloneDX + Syft | Geração de SBOMs em `quality/reports/sbom/*.cdx.json` |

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
