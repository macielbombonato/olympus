#!/usr/bin/env bash
# Nuclei (Docker) with SAFE templates only against the frontend and the gateway: HTTP protocol, intrusive/DoS/
# fuzzing/brute-force tags excluded, no OAST/interactsh callbacks (-ni), rate-limited. Templates are downloaded
# on the first run into the nuclei-home volume.
#   nuclei.sh [--no-auth]
# Severity: nuclei critical/high/medium/low map 1:1 (info is never counted).
# Reports: quality/reports/runtime/nuclei/nuclei-<target>.jsonl
set -euo pipefail
. "$(dirname "$0")/lib.sh"
validate_severity; require_docker; require_cmd jq
AUTH=1; [ "${1:-}" = --no-auth ] && AUTH=0
require_stack
OUT=$(runtime_report_dir nuclei)
HEADER=()
if [ "$AUTH" = 1 ]; then TOKEN=$(scan_token) || exit 2; HEADER=(-H "Authorization: Bearer $TOKEN"); fi

TOTAL=0 ERROR=0
MIN=$(sev_rank "$SEVERITY")
for target in "frontend:$FRONTEND_URL_DOCKER" "gateway:$GATEWAY_URL_DOCKER"; do
  name=${target%%:*}; url=${target#*:}
  report="$OUT/nuclei-$name.jsonl"; rm -f "$report"
  step "Nuclei — $name ($url)"
  rc=0
  tool_compose run --rm -T nuclei -u "$url" -pt http \
    -etags dos,fuzz,fuzzing,intrusive,brute-force,bruteforce -ni -rate-limit 50 -timeout 10 \
    -silent -jsonl -o "/reports/nuclei-$name.jsonl" ${HEADER[@]+"${HEADER[@]}"} || rc=$?
  [ "$rc" = 0 ] || { err "nuclei failed on $name (exit $rc)"; ERROR=1; continue; }
  [ -f "$report" ] || : >"$report"
  jq -r '"    \(.info.severity)\t\(.["template-id"])\t\(.["matched-at"])"' "$report" | sort -u | head -40
  n=$(jq -s --argjson min "$MIN" 'def rank: if . == "critical" then 4 elif . == "high" then 3 elif . == "medium" then 2 elif . == "low" then 1 else 0 end;
       [.[] | select((.info.severity | rank) >= $min and (.info.severity | rank) > 0)] | length' "$report")
  TOTAL=$((TOTAL + n))
done
[ "$ERROR" = 0 ] || [ "$TOTAL" -gt 0 ] || finish nuclei "?" "$OUT" 2
finish nuclei "$TOTAL" "$OUT"
