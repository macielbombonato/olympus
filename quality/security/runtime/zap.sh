#!/usr/bin/env bash
# OWASP ZAP scans against the running stack.
#   zap.sh baseline   passive: spider + passive rules on the frontend; OpenAPI import of the gateway API with
#                     passive rules only (-S), authenticated with the root JWT
#   zap.sh full       ACTIVE (attacks): zap-full-scan on the frontend + active OpenAPI scan of the gateway API
#   --no-auth         do not log in (API scan sees only public endpoints / 401s)
#   --ajax            also run the AJAX spider on the frontend (SPA routes; slower)
#   --api-spec FILE   OpenAPI file inside quality/security/runtime/openapi/ (default olympus-gateway.yaml)
# The services expose no springdoc spec, so openapi/olympus-gateway.yaml is a hand-written minimal contract
# (keep it in sync with docs/api-contract.md).
# Severity: ZAP High -> HIGH, Medium -> MEDIUM, Low -> LOW (ZAP has no "critical"; CRITICAL counts High).
# Reports: quality/reports/runtime/zap/zap-<mode>-<target>.{html,json,md}
set -euo pipefail
. "$(dirname "$0")/lib.sh"
validate_severity; require_docker; require_cmd jq

MODE=${1:-baseline}; shift || true
AUTH=1 AJAX=0 SPEC=olympus-gateway.yaml
while [ $# -gt 0 ]; do
  case "$1" in
    --no-auth) AUTH=0 ;;
    --ajax) AJAX=1 ;;
    --api-spec) SPEC=$(basename "$2"); shift ;;
    *) err "unknown option $1"; exit 2 ;;
  esac
  shift
done
case "$MODE" in baseline|full) ;; *) err "mode must be baseline|full"; exit 2 ;; esac
require_stack
OUT=$(runtime_report_dir zap)

# ZAP's authentication env vars (ZAP_AUTH_HEADER*, see docker-compose.yml) add the header to every request
# whose host matches ZAP_AUTH_HEADER_SITE — never to third-party hosts ZAP may discover.
ZAP_AUTH_HEADER_VALUE="" ZAP_AUTH_HEADER_SITE=""
if [ "$AUTH" = 1 ]; then
  TOKEN=$(scan_token) || exit 2
  ZAP_AUTH_HEADER_VALUE="Bearer $TOKEN"
  ZAP_AUTH_HEADER_SITE=$(host_of "$GATEWAY_URL_DOCKER")
  info "authenticated as $OLYMPUS_SCAN_USER (header sent to $ZAP_AUTH_HEADER_SITE)"
fi
export ZAP_AUTH_HEADER_VALUE ZAP_AUTH_HEADER_SITE

ERROR=0
zap() { # zap <report-stem> <script> args...
  local stem=$1 script=$2; shift 2
  rm -f "$OUT/$stem.json"
  step "ZAP $script → $stem"
  local rc=0
  tool_compose run --rm -T zap "$script" "$@" -r "$stem.html" -J "$stem.json" -w "$stem.md" -I || rc=$?
  # Exit codes: 0 ok, 1 FAIL rules, 2 WARN rules, 3 error. Findings are judged from the JSON below.
  if [ "$rc" -ge 3 ] || [ ! -s "$OUT/$stem.json" ]; then err "ZAP $script failed (exit $rc)"; ERROR=1; fi
}

if [ "$MODE" = baseline ]; then
  spider=(-m 2); [ "$AJAX" = 1 ] && spider+=(-j)
  zap zap-baseline-frontend zap-baseline.py -t "$FRONTEND_URL_DOCKER" "${spider[@]}"
  zap zap-api-baseline-gateway zap-api-scan.py -t "/zap/openapi/$SPEC" -f openapi -O "$GATEWAY_URL_DOCKER" -S
else
  spider=(-m 5); [ "$AJAX" = 1 ] && spider+=(-j)
  zap zap-full-frontend zap-full-scan.py -t "$FRONTEND_URL_DOCKER" "${spider[@]}"
  zap zap-api-full-gateway zap-api-scan.py -t "/zap/openapi/$SPEC" -f openapi -O "$GATEWAY_URL_DOCKER"
fi

MIN=$(sev_rank "$SEVERITY"); [ "$MIN" -gt 3 ] && MIN=3
TOTAL=0
for json in "$OUT"/zap-*"$MODE"*.json; do
  [ -s "$json" ] || continue
  jq -r '.site[]? | .["@name"] as $s | .alerts[]? | "    \(.riskdesc)\t\(.alert // .name)\t\($s) (\(.count) instance(s))"' "$json" \
    | sort -r | head -40
  n=$(jq --argjson min "$MIN" '[.site[]?.alerts[]? | select((.riskcode | tonumber) >= $min)] | length' "$json")
  TOTAL=$((TOTAL + n))
done
[ "$ERROR" = 0 ] || [ "$TOTAL" -gt 0 ] || finish "zap-$MODE" "?" "$OUT" 2
finish "zap-$MODE" "$TOTAL" "$OUT"
