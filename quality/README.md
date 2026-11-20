# quality/ — code quality and security tooling

Everything runs locally with Docker (pinned images, no `latest`) and never changes the shipped images: the
scripts call Maven scanners by fully-qualified plugin goals, so they also work on module repos. For plain Maven
use, the root `pom.xml` has two opt-in profiles reading the same config files (see [Maven profiles](#maven-profiles)).
Commands, defaults and how to read the reports: [docs/quality-security.md](../docs/quality-security.md).
Decision record: [ADR 0010](../docs/adr/0010-quality-gates-sonarqube-and-security-scanning.md).

```
quality/
├── versions.env                     pinned image tags / plugin coordinates (single source of truth)
├── lib/common.sh                    shared helpers: severity mapping, reports, summary table, Maven/Docker runners
├── scripts/coverage-summary.sh      JaCoCo line/branch % per module (after mvn verify)
├── checkstyle/checkstyle.xml        reporting-only Checkstyle rules (mvn -Pquality verify)
├── sonarqube/                       SonarQube Community Build + Postgres (127.0.0.1:9000)
│   ├── docker-compose.yml
│   ├── .env.example                 → .env (gitignored): SONAR_BIND_ADDRESS, SONAR_HOST_PORT, admin password
│   ├── bootstrap.sh                 admin password, projects olympus + olympus-frontend, token (.token), 90% gate
│   └── analyze.sh                   mvn verify + Maven scanner (olympus), vitest + scanner CLI (olympus-frontend)
├── security/
│   ├── build-time.sh                build-time orchestrator (fast by default, --heavy opt-in)
│   ├── scan-secrets.sh              Gitleaks                     fast
│   ├── scan-sast.sh                 Semgrep (+ config/semgrep-olympus.yml)   fast
│   ├── scan-npm-audit.sh            npm audit --omit=dev         fast
│   ├── scan-dockerfiles.sh          Hadolint                     fast
│   ├── scan-iac.sh                  Trivy config (k8s, rendered overlays, templates/module/k8s) + Compose policy   fast
│   ├── scan-kube-linter.sh          kube-linter on rendered manifests        fast
│   ├── scan-dependency-check.sh     OWASP Dependency-Check       heavy
│   ├── scan-spotbugs.sh             SpotBugs + FindSecBugs       heavy
│   ├── scan-images.sh               Trivy image scan (olympus/*) heavy
│   ├── sbom.sh                      CycloneDX SBOMs (Maven, Syft) heavy
│   ├── config/                      gitleaks, hadolint, semgrep, spotbugs, dependency-check, trivy, kube-linter
│   ├── docker-compose.security-scan.yml   compose override: SECURITY_SCAN=true for every image build
│   ├── hooks/                       opt-in git pre-commit (Gitleaks on staged changes) + installer
│   └── runtime/                     run-time orchestrator against the RUNNING local stack
│       ├── run.sh                   --baseline (default) | --full | --pentest --i-own-this-target
│       ├── headers-check.sh         security headers, CORS reflection, actuator exposure (curl)
│       ├── api-smoke.sh             /internal blocked, JWT required (alg=none), cross-tenant isolation
│       ├── containers.sh            docker inspect hardening (privileged, caps, docker.sock, host ports)
│       ├── zap.sh  nuclei.sh  nikto.sh  pentest.sh (ffuf + sqlmap)
│       ├── docker-compose.yml       tool containers (profile "tools", olympus-net)
│       └── .env.example             → .env (gitignored): targets + scan user for the JWT login
└── reports/                         generated, gitignored (quality/reports/<tool>/, runtime/<tool>/)
```

Related entry points outside this folder: `scripts/verify.sh` (tests + coverage + fast security checks),
`scripts/build-secure.sh` (image build with `SECURITY_SCAN=true`), `scripts/lint-shell.sh` (bash -n +
ShellCheck), `.github/workflows/quality-security.yml` (CI).

## Three layers

```mermaid
flowchart LR
  subgraph code["Source (no running stack)"]
    direction TB
    BT["build-time.sh<br/>fast: Gitleaks · Semgrep · npm audit<br/>Hadolint · IaC/Compose · kube-linter"]
    HV["build-time.sh --heavy<br/>Dependency-Check · SpotBugs+FindSecBugs<br/>Trivy images · SBOM"]
    SQ["SonarQube<br/>bugs · smells · hotspots<br/>coverage gate 90%"]
  end
  subgraph img["docker build"]
    DB["SECURITY_SCAN=true<br/>(default false)"]
  end
  subgraph run["Running local stack"]
    RT["runtime/run.sh<br/>baseline: headers · API smoke · containers<br/>ZAP passive · Nuclei safe · Nikto"]
    FU["--full: ZAP active"]
    PT["--pentest: ffuf · sqlmap<br/>(local targets only)"]
  end
  BT --> HV
  HV -. same Maven goals .-> DB
  DB --> RT
  RT --> FU --> PT
  BT --> R[(quality/reports/)]
  HV --> R
  RT --> R
  SQ --> UI[[localhost:9000]]
```

| Layer | When | Default | Fails on |
| --- | --- | --- | --- |
| Build-time fast | every PR, `scripts/verify.sh` | on | HIGH+ |
| Build-time heavy | weekly CI, before a release | off (`--heavy`) | HIGH+ (SBOM never fails) |
| Docker `SECURITY_SCAN` | `scripts/build-secure.sh` | off | HIGH+ |
| Run-time baseline | after `docker compose up` | manual | HIGH+ |
| Run-time full / pentest | dedicated local session | off | HIGH+ |
| SonarQube | on demand, optional CI | off (needs server) | quality gate |
