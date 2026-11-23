#!/usr/bin/env bash
# Detecção de segredos com Gitleaks (Docker ou binário local).
# Modo padrão `git` (histórico), ou `GITLEAKS_MODE=dir` (working tree atual antes do primeiro commit).
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd jq

MODE=${GITLEAKS_MODE:-git}
[ -d "$ROOT/.git" ] || MODE=dir
OUT=$(report_dir gitleaks)
REPORT="$OUT/gitleaks.json"
rm -f "$REPORT"
step "Gitleaks ($MODE) — $GITLEAKS_IMAGE"

ARGS=("$MODE" /repo --config /repo/quality/security/config/gitleaks.toml
      --report-format json --report-path /out/gitleaks.json --redact --no-banner --exit-code 0)
[ "$MODE" = git ] && [ -n "${GITLEAKS_LOG_OPTS:-}" ] && ARGS+=(--log-opts "$GITLEAKS_LOG_OPTS")

rc=0
if have gitleaks; then
  gitleaks "$MODE" "$ROOT" --config "$ROOT/quality/security/config/gitleaks.toml" \
    --report-format json --report-path "$REPORT" --redact --no-banner --exit-code 0 \
    ${GITLEAKS_LOG_OPTS:+--log-opts "$GITLEAKS_LOG_OPTS"} || rc=$?
else
  require_docker
  docker run --rm -v "$ROOT:/repo:ro" -v "$OUT:/out" \
    -e GIT_CONFIG_COUNT=1 -e GIT_CONFIG_KEY_0=safe.directory -e GIT_CONFIG_VALUE_0='*' \
    "$GITLEAKS_IMAGE" "${ARGS[@]}" || rc=$?
fi

[ -f "$REPORT" ] || finish gitleaks "?" "$REPORT" "$rc"
COUNT=$(jq 'length' "$REPORT")
[ "$COUNT" = 0 ] || jq -r '.[] | "    \(.RuleID)\t\(.File):\(.StartLine)\t\(.Commit[0:8] // "")"' "$REPORT" | head_lines 50
finish gitleaks "$COUNT" "$REPORT" "$rc"
