#!/usr/bin/env bash
# Verificação completa local do módulo (espelho do job `fast` de .github/workflows/module-ci.yml):
#   1. mvn verify (testes + migrations Flyway H2 + gate JaCoCo >= 90% linhas / >= 80% branches);
#   2. frontend (se existir frontend/package.json): typecheck, lint, testes/coverage e build;
#   3. checks rápidos de segurança em build-time (quality/security/build-time.sh).
#
# Uso:
#   scripts/verify.sh
#   SKIP_SECURITY=1 scripts/verify.sh     # útil offline ou sem Docker
#   SKIP_FRONTEND=1 scripts/verify.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
MVN="${MVN:-mvn}"
read -r -a MVN_EXTRA <<<"${MAVEN_ARGS:-}"

echo "==> [1/3] mvn verify (testes + gates JaCoCo)"
"$MVN" -B ${MVN_EXTRA[@]+"${MVN_EXTRA[@]}"} verify
quality/scripts/coverage-summary.sh

if [ "${SKIP_FRONTEND:-0}" != 1 ] && [ -f frontend/package.json ]; then
  echo "==> [2/3] frontend"
  (
    cd frontend
    [ -d node_modules ] || npm ci --no-audit --no-fund
    npm run typecheck --if-present
    npm run lint --if-present
    if node -e "process.exit(require('./package.json').scripts?.['test:coverage'] ? 0 : 1)"; then
      npm run test:coverage
    else
      npm test --if-present
    fi
    npm run build --if-present
  )
else
  echo "==> [2/3] frontend: sem frontend/package.json (ou SKIP_FRONTEND=1)"
fi

if [ "${SKIP_SECURITY:-0}" = 1 ]; then
  echo "==> [3/3] segurança em build-time ignorada (SKIP_SECURITY=1)"
else
  echo "==> [3/3] checks rápidos de segurança em build-time"
  quality/security/build-time.sh
fi
echo "verify: OK"
