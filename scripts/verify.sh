#!/usr/bin/env bash
# Full local verification — the same steps as the `fast` job of .github/workflows/quality-security.yml:
#   1. mvn verify: every Java module (incl. the module SDK) with tests and the JaCoCo gate (90% line / 80% branch);
#   2. frontend: typecheck, lint and coverage when those npm scripts exist, tests, production build;
#   3. fast build-time security checks (quality/security/build-time.sh: Gitleaks, Semgrep, npm audit, Hadolint,
#      IaC, kube-linter — needs Docker). Heavy checks: quality/security/build-time.sh --heavy.
#
#   scripts/verify.sh
#   SKIP_SECURITY=1 scripts/verify.sh                  # skip step 3 (e.g. offline / no Docker)
#   SKIP_FRONTEND=1 scripts/verify.sh
#   MAVEN_ARGS="-o -Dmaven.repo.local=.tmp/m2" scripts/verify.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
MVN="${MVN:-mvn}"
read -r -a MVN_EXTRA <<<"${MAVEN_ARGS:-}"

echo "==> [1/3] mvn verify (tests + coverage gates)"
"$MVN" -B ${MVN_EXTRA[@]+"${MVN_EXTRA[@]}"} verify
quality/scripts/coverage-summary.sh

if [ "${SKIP_FRONTEND:-0}" != 1 ]; then
  echo "==> [2/3] frontend"
  (
    cd frontend
    [ -d node_modules ] || npm ci --no-audit --no-fund
    npm run typecheck
    npm run lint --if-present
    if node -e "process.exit(require('./package.json').scripts['test:coverage'] ? 0 : 1)"; then
      npm run test:coverage
    else
      npm test
    fi
    npm run build
  )
fi

if [ "${SKIP_SECURITY:-0}" = 1 ]; then
  echo "==> [3/3] security checks skipped (SKIP_SECURITY=1)"
else
  echo "==> [3/3] fast build-time security checks"
  quality/security/build-time.sh
fi
echo "verify: OK"
