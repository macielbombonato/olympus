#!/usr/bin/env bash
# Secret scanning with Gitleaks (Docker). Every leak counts as a finding regardless of $SEVERITY.
#   quality/security/scan-secrets.sh                 # committed history (what would be pushed)
#   GITLEAKS_MODE=dir quality/security/scan-secrets.sh   # working tree, including untracked files (and your .env!)
#   GITLEAKS_LOG_OPTS="origin/main..HEAD" ...          # only new commits (CI on pull requests)
# Report: quality/reports/gitleaks/gitleaks.json (secrets redacted).
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_docker; require_cmd jq

MODE=${GITLEAKS_MODE:-git}
OUT=$(report_dir gitleaks)
REPORT="$OUT/gitleaks.json"
rm -f "$REPORT"
step "Gitleaks ($MODE) — $GITLEAKS_IMAGE"

ARGS=("$MODE" /repo --config /repo/quality/security/config/gitleaks.toml
      --report-format json --report-path /out/gitleaks.json --redact --no-banner --exit-code 0)
[ "$MODE" = git ] && [ -n "${GITLEAKS_LOG_OPTS:-}" ] && ARGS+=(--log-opts "$GITLEAKS_LOG_OPTS")

rc=0
# GIT_CONFIG_* marks the bind-mounted repo as safe (its owner differs from the container user).
docker run --rm -v "$ROOT:/repo:ro" -v "$OUT:/out" \
  -e GIT_CONFIG_COUNT=1 -e GIT_CONFIG_KEY_0=safe.directory -e GIT_CONFIG_VALUE_0='*' \
  "$GITLEAKS_IMAGE" "${ARGS[@]}" || rc=$?

[ -f "$REPORT" ] || finish gitleaks "?" "$REPORT" "$rc"
COUNT=$(jq 'length' "$REPORT")
[ "$COUNT" = 0 ] || jq -r '.[] | "    \(.RuleID)\t\(.File):\(.StartLine)\t\(.Commit[0:8] // "")"' "$REPORT" | head_lines 50
finish gitleaks "$COUNT" "$REPORT" "$rc"
