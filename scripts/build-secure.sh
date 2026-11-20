#!/usr/bin/env bash
# Builds the platform images with the build-time security gate on (SECURITY_SCAN=true), so the build fails on
# HIGH+ vulnerable dependencies (Dependency-Check / npm audit; SpotBugs+FindSecBugs with --full).
#   scripts/build-secure.sh                       # whole stack, level fast
#   scripts/build-secure.sh --full gateway        # one service, level full
#   NVD_API_KEY=... scripts/build-secure.sh       # key passed as a BuildKit secret (temporary file, removed after)
#   OLYMPUS_SECURITY_SCAN_SEVERITY=CRITICAL scripts/build-secure.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

LEVEL=${OLYMPUS_SECURITY_SCAN_LEVEL:-fast}
SERVICES=()
while [ $# -gt 0 ]; do
  case "$1" in
    --full) LEVEL=full ;;
    --fast) LEVEL=fast ;;
    -h|--help) sed -n '2,7p' "$0"; exit 0 ;;
    *) SERVICES+=("$1") ;;
  esac
  shift
done

SECRET_FILE=/dev/null
if [ -n "${NVD_API_KEY:-}" ]; then
  SECRET_FILE=$(mktemp); trap 'rm -f "$SECRET_FILE"' EXIT
  printf '%s' "$NVD_API_KEY" >"$SECRET_FILE"
else
  echo "NVD_API_KEY not set: Dependency-Check runs without a key (first NVD download is slow; cached afterwards)" >&2
fi

NVD_API_KEY_FILE=${NVD_API_KEY_FILE:-$SECRET_FILE} OLYMPUS_SECURITY_SCAN_LEVEL=$LEVEL \
  docker compose -f docker-compose.yml -f quality/security/docker-compose.security-scan.yml \
  build --progress=plain ${SERVICES[@]+"${SERVICES[@]}"}
