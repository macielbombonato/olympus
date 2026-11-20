# ADR 0010 — Quality gates, SonarQube and security scanning

- Status: accepted

## Context

Olympus is the base for future projects and for modules written by other teams (often with an AI agent). Before
this decision the Java modules had between 20% and 91% line coverage (olympus-common 19.8%, core-service 44.4%,
auth-service 55.1%), the frontend 7.9%, and nothing checked dependencies, secrets, Dockerfiles, manifests or the
running stack. Some clients block external SaaS, so every tool has to run locally.

## Decision

### 1. Coverage is a build gate

- JaCoCo runs on every `mvn verify` (root `pom.xml`; the module SDK repeats it because it has its own parent).
  A module fails below **90% line / 80% branch** coverage (`coverage.line.minimum`, `coverage.branch.minimum`).
  Aggregate report: `coverage/` → `target/site/jacoco-aggregate/`.
- Exclusions are minimal and listed in one place (root `pom.xml`, mirrored in SonarQube): `*Application`
  (Spring Boot `main`) and `*Properties` (configuration holders without logic). Anything else must be tested.
- The frontend runs vitest with `@vitest/coverage-v8`; thresholds 90% lines/statements/functions and ≥ 80%
  branches. An i18n completeness test keeps `en` and `pt-BR` in sync.
- `scripts/new-module.sh` generates modules with the same JaCoCo gate (90% line) and a `security` profile.

### 2. SonarQube is local and optional

`quality/sonarqube/` runs a pinned SonarQube Community Build + Postgres bound to `127.0.0.1`, on its own Docker
network (not `olympus-net`). `bootstrap.sh` is idempotent (admin password, projects, token in a gitignored file,
quality gate with 90% coverage); `analyze.sh` runs the tests and the scanners. CI runs Sonar only when
`SONAR_TOKEN`/`SONAR_HOST_URL` secrets exist.

### 3. Security scanning in three layers

| Layer | Tools | Default |
| --- | --- | --- |
| Build-time fast | Gitleaks, Semgrep (+ Olympus rules), npm audit, Hadolint, Trivy config/IaC, kube-linter | on in `scripts/verify.sh` and CI |
| Build-time heavy | OWASP Dependency-Check (CVSS ≥ 7), SpotBugs + Find Security Bugs, Trivy images, SBOM | opt-in (`--heavy`, weekly CI) |
| Run-time | headers/CORS/actuator checks, API smoke (`/internal`, JWT `alg=none`, cross-tenant), container hardening, ZAP baseline/API, Nuclei, Nikto; ffuf/sqlmap only with `--pentest --i-own-this-target` on local targets | manual, against the local stack |

- Single entry points: `quality/security/build-time.sh` (alias `scripts/security-check.sh`) and
  `quality/security/runtime/run.sh`. Reports go to `quality/reports/` (gitignored); exit code is non-zero on
  findings ≥ HIGH; a tool whose image is missing is reported, not silently passed.
- Plain Maven: `mvn -Psecurity verify` runs SpotBugs/FindSecBugs and Dependency-Check with the same filter and
  suppression files (`quality/security/config/`). `mvn -Pquality verify` runs Checkstyle as a report.
- Skip switches: `SKIP_SECURITY=1` (scripts), `-Dsecurity.skip=true` (Maven profile), `SECURITY_SCAN=false`
  (Docker build arg, the default — images are unchanged unless asked).
- Every suppression (Dependency-Check, SpotBugs, Gitleaks, Trivy, Hadolint, kube-linter) carries a reason.
- Falco is documented, not wired: it needs privileged access that contradicts the container hardening here.

### 4. Hardening in code, covered by tests

- Gateway `SecurityHeadersWebFilter`: `nosniff`, `Referrer-Policy`, `X-Frame-Options: SAMEORIGIN`,
  `Permissions-Policy` on every response, HSTS when `olympus.security.hsts-enabled` (on in the `prod` profile);
  headers set by a module are not overwritten. The SPA (nginx) adds the CSP.
- auth-service login rate limit: per username + client IP, 10 failures in 5 minutes → `429` with `Retry-After`
  (`olympus.security.login.*`).
- Actuator exposes only `health` and `info`; CORS has no wildcard origins.

## Consequences

- `mvn verify` is slower (tests + JaCoCo) and a PR that lowers coverage below the gate fails.
- Heavy scans need Docker and network (NVD feed; `NVD_API_KEY` is read from the environment, never committed).
- Modules generated from the template inherit the coverage gate; existing external modules must add it.
- Tool versions and images are pinned in `quality/versions.env` and the POM; upgrading them is a deliberate change.
