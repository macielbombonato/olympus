#!/usr/bin/env bash
# Nikto (Docker) against the nginx frontend (DoS tests excluded with -Tuning x6).
# Nikto has no severity: every item is counted as MEDIUM, so the default HIGH threshold reports without failing.
# Reports: quality/reports/runtime/nikto/nikto-frontend.{json,txt}
set -euo pipefail
. "$(dirname "$0")/lib.sh"
validate_severity; require_docker; require_cmd jq
require_stack
OUT=$(runtime_report_dir nikto)
rm -f "$OUT/nikto-frontend.json"
step "Nikto — $FRONTEND_URL_DOCKER"
rc=0
tool_compose run --rm -T nikto -h "$FRONTEND_URL_DOCKER" -Tuning x6 -ask no -nointeractive -maxtime 15m \
  -o /reports/nikto-frontend.json -Format json | tee "$OUT/nikto-frontend.txt" || rc=$?
[ -s "$OUT/nikto-frontend.json" ] || finish nikto "?" "$OUT" "$rc"
ITEMS=$(jq '[.. | objects | select(has("vulnerabilities")) | .vulnerabilities[]?] | length' "$OUT/nikto-frontend.json" 2>/dev/null || echo 0)
info "$ITEMS item(s) (informational, counted as MEDIUM)"
COUNT=0; [ "$(sev_rank "$SEVERITY")" -le 2 ] && COUNT=$ITEMS
finish nikto "$COUNT" "$OUT"
