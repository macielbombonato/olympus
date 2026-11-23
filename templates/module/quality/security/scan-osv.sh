#!/usr/bin/env bash
# HEAVY — OSV-Scanner (Google OSV, sem necessidade de NVD_API_KEY) sobre pom.xml e eventuais lockfiles.
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd jq

OUT=$(report_dir osv)
REPORT="$OUT/osv.json"
rm -f "$REPORT"
step "OSV-Scanner — $OSV_SCANNER_IMAGE"

rc=0
if have osv-scanner; then
  osv-scanner scan --recursive --format json --output "$REPORT" "$ROOT" || rc=$?
else
  require_docker
  docker run --rm -v "$ROOT:/src:ro" -v "$OUT:/out" "$OSV_SCANNER_IMAGE" \
    scan --recursive --format json --output /out/osv.json /src || rc=$?
fi

# osv-scanner retorna exit 1 quando encontra vulnerabilidades; apenas códigos >= 127 ou ausência de JSON indicam erro.
[ -f "$REPORT" ] || finish osv "?" "$REPORT" "$rc"
MIN=$(sev_rank "$SEVERITY")
COUNT=$(jq --argjson min "$MIN" '
  def max_score: ([.database_specific?.severity? // empty] + [.severity[]?.score? // empty]) | length;
  def rank_text: ascii_upcase | if . == "CRITICAL" then 4 elif . == "HIGH" then 3 elif . == "MEDIUM" or . == "MODERATE" then 2 elif . == "LOW" then 1 else 3 end;
  [.results[]? | .packages[]? | .vulnerabilities[]? |
    ((.database_specific.severity // "HIGH") | rank_text) as $r | select($r >= $min)] | length
' "$REPORT")
finish osv "$COUNT" "$REPORT" "$rc"
