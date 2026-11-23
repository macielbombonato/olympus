#!/usr/bin/env bash
# OWASP ZAP contra as rotas do módulo expostas pelo gateway Olympus.
set -euo pipefail
# shellcheck source=lib.sh
. "$(dirname "$0")/lib.sh"
validate_severity; require_docker; require_cmd jq

MODE=${1:-baseline}; shift || true
AUTH=1
while [ $# -gt 0 ]; do
  case "$1" in --no-auth) AUTH=0 ;; *) err "opção desconhecida: $1"; exit 2 ;; esac
  shift
done
case "$MODE" in baseline|full) ;; *) err "modo deve ser baseline|full"; exit 2 ;; esac
require_stack
OUT=$(runtime_report_dir zap)

ZAP_AUTH_HEADER_VALUE="" ZAP_AUTH_HEADER_SITE=""
if [ "$AUTH" = 1 ]; then
  TOKEN=$(scan_token) || exit 2
  ZAP_AUTH_HEADER_VALUE="Bearer $TOKEN"
  ZAP_AUTH_HEADER_SITE=$(host_of "$GATEWAY_URL_DOCKER")
fi
export ZAP_AUTH_HEADER_VALUE ZAP_AUTH_HEADER_SITE

SCRIPT=zap-baseline.py
[ "$MODE" = full ] && SCRIPT=zap-full-scan.py
STEM="zap-${MODE}-${MODULE_KEY}"
rm -f "$OUT/$STEM.json"
step "ZAP $SCRIPT → $MODULE_GATEWAY_DOCKER_BASE/ui/index.html"
rc=0
tool_compose run --rm -T zap "$SCRIPT" -t "$MODULE_GATEWAY_DOCKER_BASE/ui/index.html" -m 2 \
  -r "$STEM.html" -J "$STEM.json" -w "$STEM.md" -I || rc=$?
if [ "$rc" -ge 3 ] || [ ! -s "$OUT/$STEM.json" ]; then finish "zap-$MODE" "?" "$OUT" "$rc"; fi

MIN=$(sev_rank "$SEVERITY"); [ "$MIN" -gt 3 ] && MIN=3
COUNT=$(jq --argjson min "$MIN" '[.site[]?.alerts[]? | select((.riskcode | tonumber) >= $min)] | length' "$OUT/$STEM.json")
finish "zap-$MODE" "$COUNT" "$OUT/$STEM.json"
