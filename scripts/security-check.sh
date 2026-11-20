#!/usr/bin/env bash
# Build-time security checks (alias of quality/security/build-time.sh; same options, e.g. --heavy).
#   scripts/security-check.sh            # fast checks
#   scripts/security-check.sh --heavy    # + Dependency-Check, SpotBugs/FindSecBugs, Trivy images, SBOM
#   SKIP_SECURITY=1 scripts/security-check.sh   # no-op
# Maven-only variant (no Docker): mvn -Psecurity verify   (skip with -Dsecurity.skip=true)
set -euo pipefail
exec "$(cd "$(dirname "$0")/.." && pwd)/quality/security/build-time.sh" "$@"
