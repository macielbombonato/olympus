# Quality & security

How to run the code-quality and security tooling in [`quality/`](../quality/README.md). Everything runs in
Docker with pinned images ([`quality/versions.env`](../quality/versions.env)); no `pom.xml` is changed and the
shipped images are identical unless you opt in to the build-time gate.

## Rules of engagement

- **Only scan your own local stack** (`docker compose up` on your machine, or a test environment you own).
  `runtime/run.sh --full` and `--pentest` send real attack payloads; both refuse any target that is not
  `localhost`, `127.0.0.1`, `host.docker.internal` or the in-network `frontend`/`gateway` names.
- `--pentest` additionally requires `--i-own-this-target`. There is no override for remote targets.
- `api-smoke.sh` (run-time baseline) creates a throw-away tenant, a private file and a custom field, then
  deletes the tenant: run it against a dev database, never a shared one.
- Credentials come only from environment variables or gitignored `.env` files; the `.env.example` values are
  published dev defaults that the services reject in production.

## What is on by default

| Check | Default | Turn on / off |
| --- | --- | --- |
| Build-time fast (Gitleaks, Semgrep, npm audit, Hadolint, IaC/Compose, kube-linter) | **on** in `scripts/verify.sh` and CI on every PR | `SKIP_SECURITY=1 scripts/verify.sh` |
| Build-time heavy (Dependency-Check, SpotBugs+FindSecBugs, Trivy images, SBOM) | off | `--heavy`, or `OLYMPUS_SECURITY_HEAVY=true`; weekly in CI |
| Docker build gate `SECURITY_SCAN` | **off** (images unchanged) | `OLYMPUS_SECURITY_SCAN=true docker compose build` or `scripts/build-secure.sh` |
| Run-time baseline | manual | `quality/security/runtime/run.sh` |
| Run-time full / pentest | off | `--full` / `--pentest --i-own-this-target` |
| SonarQube | off (needs the local server) | `quality/sonarqube/*`; CI job only when `SONAR_TOKEN` + `SONAR_HOST_URL` secrets exist |
| Pre-commit hook (Gitleaks on staged changes) | not installed | `quality/security/hooks/install-hooks.sh` (`--uninstall`) |

Threshold: every scanner fails on **HIGH or above** (`--severity` / `SEVERITY=CRITICAL|HIGH|MEDIUM|LOW`).
Exit codes: `0` clean, `1` findings at/above the threshold, `2` a tool could not run (Docker down, no network).

## SonarQube

```bash
cp quality/sonarqube/.env.example quality/sonarqube/.env      # set SONAR_ADMIN_PASSWORD; ports if 9000 is taken
docker compose -f quality/sonarqube/docker-compose.yml up -d  # http://127.0.0.1:9000 (SONAR_BIND_ADDRESS:SONAR_HOST_PORT)
quality/sonarqube/bootstrap.sh                                # idempotent
quality/sonarqube/analyze.sh                                  # both projects
quality/sonarqube/analyze.sh --java-only --skip-build --wait  # reuse reports, fail on the gate
docker compose -f quality/sonarqube/docker-compose.yml down   # stop (data kept in olympus-sonar* volumes)
```

- `bootstrap.sh` replaces the factory `admin/admin` password with `SONAR_ADMIN_PASSWORD`, creates the projects
  **`olympus`** (Java reactor, Maven scanner) and **`olympus-frontend`** (TypeScript, scanner CLI with
  `frontend/sonar-project.properties`), writes a global analysis token to `quality/sonarqube/.token`
  (gitignored, `chmod 600`) and creates the **Olympus** quality gate: coverage ≥ **90%** (overall and new code),
  0 new bugs, 0 new vulnerabilities, 100% hotspots reviewed, ≤ 3% duplication on new code.
- `analyze.sh` runs `mvn verify` (JaCoCo XML; the JaCoCo `check` gate is relaxed so Sonar judges coverage —
  `--strict-coverage` keeps it) and `vitest run --coverage` (lcov) before scanning. External module repos:
  `--module /path/to/module`.
- Linux hosts need `vm.max_map_count=524288` (see the compose header). Docker Desktop already has it.

## Build-time checks (no running stack)

```bash
quality/security/build-time.sh                          # fast (default)
quality/security/build-time.sh --heavy                  # fast + heavy
quality/security/build-time.sh --heavy-only --build-images   # heavy only, docker compose build first (Trivy)
quality/security/build-time.sh --only semgrep,kube-linter
quality/security/build-time.sh --skip npm-audit --severity CRITICAL
NVD_API_KEY=... quality/security/build-time.sh --only dependency-check
GITLEAKS_MODE=dir quality/security/scan-secrets.sh      # working tree incl. untracked files (and your .env)
scripts/verify.sh                                       # mvn verify + frontend + fast checks
scripts/lint-shell.sh                                   # bash -n + ShellCheck on every *.sh
```

| Check | Tool | Scope |
| --- | --- | --- |
| `gitleaks` | Gitleaks | git history (`GITLEAKS_LOG_OPTS=origin/main..HEAD` for new commits only) |
| `semgrep` | Semgrep | registry rulesets + [`config/semgrep-olympus.yml`](../quality/security/config/semgrep-olympus.yml) (native SQL without tenant, `permitAll`, refresh token in localStorage) |
| `npm-audit` | npm | `frontend` production dependencies (`NPM_AUDIT_INCLUDE_DEV=true` for all) |
| `hadolint` | Hadolint | every Dockerfile, including `templates/module/Dockerfile` |
| `iac` | Trivy config + jq | `k8s/`, rendered overlays, `templates/module/k8s`, and Compose files (root, root + security override, `templates/module`, Sonar, runtime): privileged, host namespaces, docker.sock, caps, host port 8080, DB ports on all interfaces, unpinned images |
| `kube-linter` | kube-linter | rendered `k8s/overlays/*` and `templates/module/k8s` (gitignored secrets stubbed) |
| `dependency-check` | OWASP Dependency-Check | Java reactor; NVD cache in `~/.cache/olympus/dependency-check` (first run without `NVD_API_KEY` is very slow) |
| `spotbugs` | SpotBugs + FindSecBugs | SECURITY / MALICIOUS_CODE categories only; general bugs are Sonar's job |
| `trivy-image` | Trivy | every local `olympus/*` image (vulns + embedded secrets) |
| `sbom` | CycloneDX Maven plugin, Syft | Java, npm lockfile and images → `quality/reports/sbom/*.cdx.json` (informational) |

Skip everything with `SKIP_SECURITY=1` (honoured by `build-time.sh`, `scripts/security-check.sh` and
`scripts/verify.sh`).

### Maven profiles (no Docker)

```bash
mvn -Psecurity verify                                   # SpotBugs + FindSecBugs (offline) + Dependency-Check (NVD)
mvn -Psecurity verify -Ddependency-check.skip=true      # SpotBugs only
mvn -Psecurity verify -Dsecurity.skip=true              # profile active, every security plugin skipped
mvn -Pquality verify                                    # Checkstyle report (quality/checkstyle/checkstyle.xml), never fails
```

The profiles read the same files as the scripts (`quality/security/config/spotbugs-security-*.xml`,
`dependency-check-suppressions.xml`); Dependency-Check fails at CVSS ≥ 7 and writes to
`quality/reports/dependency-check/`. Modules generated by `scripts/new-module.sh` carry their own copy of the
profile and filters in `security/`. Frontend style: `cd frontend && npm run lint` (ESLint, warnings only);
editor settings: `.editorconfig`.

## Coverage

`mvn verify` fails a module below 90% line / 80% branch (JaCoCo); `quality/scripts/coverage-summary.sh` prints
the table. Exclusions (kept minimal, mirrored in Sonar): `*Application` (Spring Boot `main`) and `*Properties`
(`@ConfigurationProperties` holders). Baseline before the gate (line / branch):

| Module | Before | After |
| --- | --- | --- |
| olympus-common | 19.8% / 32.7% | 100.0% / 98.1% |
| olympus-module-sdk | 80.6% / 63.1% | 97.8% / 91.9% |
| auth-service | 55.1% / 48.5% | 98.3% / 94.1% |
| registry-service | 81.1% / 70.0% | 98.4% / 93.8% |
| core-service | 44.4% / 53.4% | 99.6% / 96.4% |
| gateway | 91.0% / 78.3% | 98.8% / 95.2% |
| frontend (vitest, lines) | 7.9% | |

## Hardening in code

| Where | What | Test |
| --- | --- | --- |
| gateway `SecurityHeadersWebFilter` | `nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: SAMEORIGIN`, `Permissions-Policy` on every response; HSTS when `OLYMPUS_HSTS_ENABLED=true` (default in `application-prod.yml`); never overwrites a header a module set | `SecurityHeadersWebFilterTest` |
| frontend nginx | CSP, frame-ancestors `'self'`, same base headers | `runtime/headers-check.sh` |
| auth-service `LoginAttemptLimiter` | 10 failed logins per username + IP in 5 min → `429` + `Retry-After` (`OLYMPUS_LOGIN_MAX_ATTEMPTS`, `OLYMPUS_LOGIN_WINDOW`, `OLYMPUS_LOGIN_MAX_KEYS`) | `LoginAttemptLimiterBehaviourTest`, `AuthControllerCoverageTest` |
| all services | actuator exposes `health,info` only; CORS without wildcard origins | `RegistryActuatorExposureContractTest`, `runtime/headers-check.sh` |

## Docker build gate (`SECURITY_SCAN`)

Both `docker/service.Dockerfile` and `frontend/Dockerfile` accept `SECURITY_SCAN` (default `false`). The scan
`RUN` sits after the build step and the runtime stage only copies the jar / `dist`, so with `false` the image is
unchanged; with `true` the build fails on HIGH+ findings.

| Build arg | Values | Root compose variable |
| --- | --- | --- |
| `SECURITY_SCAN` | `false` (default) / `true` | `OLYMPUS_SECURITY_SCAN` |
| `SECURITY_SCAN_LEVEL` | `fast`: Dependency-Check (services), `npm audit --omit=dev` (frontend) · `full`: + SpotBugs/FindSecBugs, all npm deps | `OLYMPUS_SECURITY_SCAN_LEVEL` |
| `SECURITY_SCAN_SEVERITY` | `HIGH` (default), `CRITICAL`, `MEDIUM`, `LOW` | `OLYMPUS_SECURITY_SCAN_SEVERITY` |

```bash
OLYMPUS_SECURITY_SCAN=true docker compose build                        # whole stack, level fast
scripts/build-secure.sh                                                # same, NVD_API_KEY passed as a BuildKit secret
scripts/build-secure.sh --full gateway                                 # one service, level full
docker build -f docker/service.Dockerfile --build-arg SERVICE=auth-service \
  --build-arg SECURITY_SCAN=true --secret id=nvd_api_key,env=NVD_API_KEY -t olympus/auth-service .
docker build --build-arg SECURITY_SCAN=true -t olympus/frontend frontend
```

The NVD key is never a build arg (it would end up in the image history): `scripts/build-secure.sh` writes it to
a temporary secret file for `quality/security/docker-compose.security-scan.yml`.

## Run-time checks (running local stack)

```bash
docker compose up -d --build
cp quality/security/runtime/.env.example quality/security/runtime/.env   # targets + scan user (dev root)
quality/security/runtime/run.sh                                  # --baseline (default)
quality/security/runtime/run.sh --full                           # + ZAP active scans
quality/security/runtime/run.sh --pentest --i-own-this-target    # + ffuf + sqlmap
quality/security/runtime/run.sh --only headers,api-smoke --no-auth
quality/security/runtime/run.sh --in-network                     # scanners use http://frontend, http://gateway:8080
```

| Level | Checks |
| --- | --- |
| `--baseline` | `headers` (CSP, frame protection, nosniff, Referrer-Policy, HSTS on https, CORS reflection, actuator exposure) · `api-smoke` (`/internal` blocked even with a spoofed key, 401 for missing/garbage/`alg=none` JWT, cross-tenant isolation) · `containers` (privileged, caps, docker.sock, unexpected host ports, module ports) · ZAP baseline (passive spider + OpenAPI import, authenticated) · Nuclei safe templates · Nikto |
| `--full` | baseline + ZAP full scan of the SPA and active OpenAPI scan of the gateway |
| `--pentest` | full + ffuf content discovery and sqlmap (level 2 / risk 1) |

ZAP logs in with `POST /api/auth/auth/login` using `OLYMPUS_SCAN_USER` / `OLYMPUS_SCAN_PASSWORD` and sends
`Authorization: Bearer <jwt>` only to the gateway host. For long full scans start the stack with
`OLYMPUS_ACCESS_TOKEN_TTL=PT2H`. `scripts/smoke-test.sh` also ends with `api-smoke.sh` (`SKIP_SECURITY=1` skips).

## Reading the reports

Every run prints a summary table (`TOOL STATUS FINDINGS REPORT`) and writes to `quality/reports/` (gitignored):

| Path | Open with |
| --- | --- |
| `gitleaks/gitleaks.json` | secrets are redacted; `RuleID`, `File:StartLine`, `Commit` |
| `semgrep/semgrep.sarif`, `spotbugs/*.sarif`, `dependency-check/*/dependency-check-report.sarif` | any SARIF viewer (VS Code SARIF extension, GitHub code scanning) |
| `dependency-check/<project>/dependency-check-report.html` | browser |
| `npm-audit/frontend.json`, `hadolint/hadolint.json`, `iac/*.json`, `kube-linter/kube-linter.json`, `trivy-image/*.json` | `jq`; the console lists the top findings |
| `sbom/*.cdx.json` | Dependency-Track, or `trivy sbom <file>` |
| `runtime/zap/*.html`, `runtime/headers/headers.json`, `runtime/api-smoke/api-smoke.txt`, `runtime/containers/containers.json`, `runtime/nuclei/*.jsonl`, `runtime/nikto/*`, `runtime/ffuf/*`, `runtime/sqlmap/*` | browser / `jq` |

Severity mapping is uniform: CRITICAL > HIGH > MEDIUM > LOW. Tools without severities count as HIGH
(`api-smoke`, `kube-linter`) or MEDIUM (Nikto, informational at the default threshold).

## Triage

Fix the finding when you can. When it is a false positive or provably not reachable, suppress it narrowly in
`quality/security/config/` with a reason, the reviewer and an expiry date:

- Dependency-Check: `dependency-check-suppressions.xml` (`until="YYYY-MM-DDZ"`)
- Trivy: `trivyignore` (`CVE-... exp:YYYY-MM-DD`)
- SpotBugs: `spotbugs-security-exclude.xml` (prefer `<Class>`/`<Method>` matches)
- Gitleaks: `gitleaks.toml` — only published dev defaults that production rejects, never a real key
- Hadolint / kube-linter: `hadolint.yaml` `ignored`, `kube-linter.yaml` `exclude`, each with a comment

## Runtime threat detection (Falco) — recommendation, not wired

Falco needs a privileged container (or the eBPF probe with `CAP_SYS_ADMIN`/`CAP_BPF`) and host `/proc`, the
opposite of the hardening enforced here, and it is not portable inside Docker Desktop. On Kubernetes:

```bash
helm repo add falcosecurity https://falcosecurity.github.io/charts
helm upgrade --install falco falcosecurity/falco -n falco --create-namespace \
  --set driver.kind=modern_ebpf --set falcosidekick.enabled=true
```

Rules to enable first: *Terminal shell in container*, *Write below etc*, *Read sensitive file untrusted*,
*Contact K8S API Server From Container* (no Olympus pod needs it), *Launch Package Management Process in Container*.

## CI

[`.github/workflows/quality-security.yml`](../.github/workflows/quality-security.yml):

- **Pull requests / pushes to `main`:** `mvn verify` (tests + JaCoCo gate), frontend typecheck/tests/build, and
  the fast build-time checks (Gitleaks limited to the PR commits). Reports are uploaded as artifacts.
- **Weekly (Monday 06:00 UTC) and manual dispatch:** heavy checks (Dependency-Check with the `NVD_API_KEY`
  secret, SpotBugs/FindSecBugs, image build + Trivy, SBOM).
- **SonarQube (optional):** runs only when the repository secrets `SONAR_TOKEN` and `SONAR_HOST_URL` are set.
