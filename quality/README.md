# `quality/` — Ferramental de qualidade de código e segurança

Todo o ferramental executa por padrão em containers Docker com imagens fixadas em [`versions.env`](versions.env) (sem `latest`) e sem contaminar as imagens de produção. Os guias completos e regras de triagem ficam em [`docs/quality-security.md`](../docs/quality-security.md); a decisão arquitetural está na [ADR 0010](../docs/adr/0010-quality-gates-sonarqube-and-security-scanning.md).

```text
quality/
├── versions.env                     versões fixadas de todas as ferramentas (fonte única da verdade)
├── lib/common.sh                    helpers compartilhados (severidades, relatórios, runners Maven/Docker)
├── scripts/coverage-summary.sh      tabela resumo JaCoCo (linhas % / branches % por módulo)
├── checkstyle/checkstyle.xml        regras Checkstyle (mvn -Pquality verify)
├── sonarqube/                       SonarQube Community + Postgres em rede isolada (olympus-sonar)
│   ├── README.md
│   ├── .env.example                 -> copiar para .env (gitignored; define SONAR_HOST_PORT e senha)
│   ├── docker-compose.yml
│   ├── bootstrap.sh                 cria projetos, grava .token e configura quality gate >= 90%
│   └── analyze.sh                   roda testes e envia cobertura + análise ao SonarQube
├── security/
│   ├── README.md                    documentação dos scanners build-time, hooks e perfis
│   ├── build-time.sh                orquestrador build-time (fast por padrão; --heavy opcional)
│   ├── scan-*.sh                    Gitleaks, Semgrep, npm-audit, Hadolint, IaC, kube-linter, Dependency-Check, SpotBugs, Trivy, SBOM
│   ├── config/                      regras/supressões (gitleaks, hadolint, semgrep, spotbugs, dependency-check, trivy, kube-linter)
│   ├── docker-compose.security-scan.yml  override para SECURITY_SCAN=true no build
│   ├── hooks/                       hook pre-commit opcional (Gitleaks no stage)
│   └── runtime/                     testes DAST contra o stack local rodando (README próprio)
├── runner/                          imagem Docker com todas as ferramentas + run.sh (bateria completa só com Docker)
└── reports/                         relatórios gerados (gitignored)
```

---

## Três camadas de verificação

```mermaid
flowchart LR
  subgraph code["Código-fonte e imagens (offline/build)"]
    direction TB
    BT["build-time.sh (fast)<br/>Gitleaks · Semgrep · npm audit<br/>Hadolint · IaC/Compose · kube-linter"]
    HV["build-time.sh --heavy<br/>Dependency-Check · SpotBugs+FindSecBugs<br/>Trivy imagens · SBOM CycloneDX"]
    SQ["SonarQube<br/>bugs · smells · hotspots<br/>gate >= 90%"]
  end
  subgraph img["docker build"]
    DB["SECURITY_SCAN=true<br/>(padrão false)"]
  end
  subgraph run["Stack local rodando (:3000 / :8088)"]
    RT["runtime/run.sh (--baseline)<br/>headers · api-smoke · containers<br/>ZAP passivo · Nuclei seguro · Nikto"]
    FU["--full: ZAP ativo"]
    PT["--pentest: ffuf · sqlmap<br/>(somente alvos locais)"]
  end

  BT --> HV
  HV -. "mesmos plugins Maven" .-> DB
  DB --> RT --> FU --> PT
  BT & HV & RT --> R[(quality/reports/)]
  SQ --> UI[["127.0.0.1:${SONAR_HOST_PORT:-9000}"]]
```

| Camada | Quando usar | Padrão | Falha em |
| --- | --- | --- | --- |
| Build-time fast | Todo PR, `scripts/verify.sh` | **Ligada** | `HIGH` ou `CRITICAL` |
| Build-time heavy | CI semanal ou pré-release | Opt-in (`--heavy`) | `HIGH`+ *(SBOM apenas informa)* |
| Docker `SECURITY_SCAN` | `scripts/build-secure.sh` | Desligada | `HIGH`+ |
| Run-time baseline | Após `docker compose up -d` | Manual | `HIGH`+ |
| Run-time full / pentest | Sessão local dedicada | Desligada | `HIGH`+ |
| SonarQube | Sob demanda ou CI com secrets | Desligada | Quality Gate `< 90%` |

---

## Sub-documentações desta pasta

- [`quality/sonarqube/README.md`](sonarqube/README.md) — Subir SonarQube local, configurar `SONAR_HOST_PORT` (ex.: `9001` se `9000` estiver em uso), bootstrap e análise.
- [`quality/security/README.md`](security/README.md) — Todos os scanners build-time, perfis Maven `-Psecurity` / `-Pquality`, pre-commit hook e workaround `IAC_SKIP_TRIVY=1`.
- [`quality/security/runtime/README.md`](security/runtime/README.md) — Testes runtime/DAST contra `http://localhost:3000` e `http://localhost:8088`.
- [`quality/runner/README.md`](runner/README.md) — Rodar a bateria completa em qualquer máquina tendo só o Docker (`quality/runner/run.sh all`), riscos do `docker.sock` e limitações.
