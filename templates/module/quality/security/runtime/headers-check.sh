#!/usr/bin/env bash
# Valida cabeçalhos HTTP de segurança, iframe framing, CORS e exposição de actuator do módulo via gateway.
set -euo pipefail
# shellcheck source=lib.sh
. "$(dirname "$0")/lib.sh"
validate_severity; require_cmd curl; require_cmd jq
OUT=$(runtime_report_dir headers)
REPORT="$OUT/headers.json"
FINDINGS=$(mktemp); HDRS=$(mktemp); trap 'rm -f "$FINDINGS" "$HDRS"' EXIT
step "Headers HTTP do módulo — $MODULE_GATEWAY_BASE"

add() {
  jq -cn --arg s "$1" --arg u "$2" --arg c "$3" --arg d "$4" '{severity: $s, url: $u, check: $c, detail: $d}' >>"$FINDINGS"
  printf '    %-8s %-28s %s  %s\n' "$1" "$3" "$2" "$4"
}
fetch() {
  { "${CURL[@]}" -m 15 -o /dev/null -D - "$@" 2>/dev/null || true; } | tr -d '\r' | awk 'NR==1 || /:/ {
      i = index($0, ":"); if (i) print tolower(substr($0, 1, i - 1)) ":" substr($0, i + 1); else print }' >"$HDRS"
  awk 'NR==1 {print $2}' "$HDRS"
}
hdr() { { grep -i "^$1:" "$HDRS" || true; } | head -1 | cut -d: -f2- | sed 's/^ *//'; }

for url in "$MODULE_GATEWAY_BASE/.well-known/module-manifest" "$MODULE_GATEWAY_BASE/ui/index.html"; do
  code=$(fetch "$url")
  [ -n "$code" ] || { add HIGH "$url" unreachable "sem resposta HTTP"; continue; }
  [ "$(hdr x-content-type-options | tr '[:upper:]' '[:lower:]')" = nosniff ] || add MEDIUM "$url" x-content-type-options "ausente ou != nosniff"
  if [ -z "$(hdr x-frame-options)" ] && [[ "$(hdr content-security-policy)" != *frame-ancestors* ]]; then
    add MEDIUM "$url" frame-protection "sem X-Frame-Options ou CSP frame-ancestors"
  fi
done

EVIL=https://evil.example
fetch "$MODULE_GATEWAY_BASE/.well-known/module-manifest" -H "Origin: $EVIL" >/dev/null
acao=$(hdr access-control-allow-origin)
if [ "$acao" = "$EVIL" ] || { [ "$acao" = "*" ] && [ "$(hdr access-control-allow-credentials)" = true ]; }; then
  add HIGH "$MODULE_GATEWAY_BASE/.well-known/module-manifest" cors-origin-reflection "Access-Control-Allow-Origin: $acao"
fi

for ep in env heapdump threaddump configprops beans mappings loggers metrics prometheus shutdown; do
  code=$(fetch "$MODULE_GATEWAY_BASE/actuator/$ep")
  case "$code" in 200|204) add HIGH "$MODULE_GATEWAY_BASE/actuator/$ep" actuator-exposed "HTTP $code" ;; esac
done

jq -s '.' "$FINDINGS" >"$REPORT"
MIN=$(sev_rank "$SEVERITY")
COUNT=$(jq --argjson min "$MIN" 'def rank: if . == "CRITICAL" then 4 elif . == "HIGH" then 3 elif . == "MEDIUM" then 2 else 1 end;
  [.[] | select((.severity | rank) >= $min)] | length' "$REPORT")
finish headers "$COUNT" "$REPORT"
