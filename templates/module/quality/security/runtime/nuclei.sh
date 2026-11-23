#!/usr/bin/env bash
# Nuclei com templates seguros contra a entrada do módulo no gateway.
set -euo pipefail
# shellcheck source=lib.sh
. "$(dirname "$0")/lib.sh"
validate_severity; require_docker; require_cmd jq
AUTH=1; [ "${1:-}" = --no-auth ] && AUTH=0
require_stack
OUT=$(runtime_report_dir nuclei)
HEADER=()
if [ "$AUTH" = 1 ]; then TOKEN=$(scan_token) || exit 2; HEADER=(-H "Authorization: Bearer $TOKEN"); fi

REPORT="$OUT/nuclei-$MODULE_KEY.jsonl"
rm -f "$REPORT"
step "Nuclei — $MODULE_GATEWAY_DOCKER_BASE/.well-known/module-manifest"
rc=0
tool_compose run --rm -T nuclei -u "$MODULE_GATEWAY_DOCKER_BASE/.well-known/module-manifest" -pt http \
  -etags dos,fuzz,fuzzing,intrusive,brute-force,bruteforce -ni -rate-limit 50 -timeout 10 \
  -silent -jsonl -o "/reports/nuclei-$MODULE_KEY.jsonl" ${HEADER[@]+"${HEADER[@]}"} || rc=$?
[ "$rc" = 0 ] || finish nuclei "?" "$REPORT" "$rc"
[ -f "$REPORT" ] || : >"$REPORT"

MIN=$(sev_rank "$SEVERITY")
COUNT=$(jq -s --argjson min "$MIN" 'def rank: if . == "critical" then 4 elif . == "high" then 3 elif . == "medium" then 2 elif . == "low" then 1 else 0 end;
     [.[] | select((.info.severity | rank) >= $min and (.info.severity | rank) > 0)] | length' "$REPORT")
finish nuclei "$COUNT" "$REPORT"
