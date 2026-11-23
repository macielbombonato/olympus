#!/usr/bin/env bash
# HTTP security headers / exposure check with curl (host side, no Docker). The stack serves plain HTTP locally,
# so testssl.sh is not used; HSTS is required only when a target URL is https://.
# Checks (severity):
#   SPA documents (/, /index.html, a client route): Content-Security-Policy (MEDIUM), frame protection via
#     X-Frame-Options or CSP frame-ancestors (MEDIUM), X-Content-Type-Options: nosniff (MEDIUM),
#     Referrer-Policy (LOW), Strict-Transport-Security on https (HIGH), Server header without version (LOW)
#   API through nginx and the gateway: X-Content-Type-Options: nosniff (MEDIUM)
#   CORS: an untrusted Origin must not be reflected in Access-Control-Allow-Origin (HIGH)
#   Actuator: only health/info may be reachable from outside (/actuator/env, heapdump... => HIGH)
# Report: quality/reports/runtime/headers/headers.json
set -euo pipefail
. "$(dirname "$0")/lib.sh"
validate_severity; require_cmd curl; require_cmd jq
OUT=$(runtime_report_dir headers)
REPORT="$OUT/headers.json"
FINDINGS=$(mktemp); HDRS=$(mktemp); trap 'rm -f "$FINDINGS" "$HDRS"' EXIT
step "Security headers — $FRONTEND_URL, $GATEWAY_URL"

add() { # add <severity> <url> <check> <detail>
  jq -cn --arg s "$1" --arg u "$2" --arg c "$3" --arg d "$4" '{severity: $s, url: $u, check: $c, detail: $d}' >>"$FINDINGS"
  printf '    %-8s %-28s %s  %s\n' "$1" "$3" "$2" "$4"
}
fetch() { # fetch <url> [curl args] -> headers in $HDRS (lower-cased names), prints status
  { "${CURL[@]}" -m 15 -o /dev/null -D - "$@" 2>/dev/null || true; } | tr -d '\r' | awk 'NR==1 || /:/ {
      i = index($0, ":"); if (i) print tolower(substr($0, 1, i - 1)) ":" substr($0, i + 1); else print }' >"$HDRS"
  awk 'NR==1 {print $2}' "$HDRS"
}
# A missing header must yield an empty string, not a failing pipeline (set -e + pipefail would abort the script).
hdr() { { grep -i "^$1:" "$HDRS" || true; } | head -1 | cut -d: -f2- | sed 's/^ *//'; }

for path in / /index.html /users; do
  url="$FRONTEND_URL$path"
  code=$(fetch "$url")
  [ -n "$code" ] || { add HIGH "$url" unreachable "no HTTP response"; continue; }
  csp=$(hdr content-security-policy)
  [ -n "$csp" ] || add MEDIUM "$url" content-security-policy "missing"
  if [ -z "$(hdr x-frame-options)" ] && [[ "$csp" != *frame-ancestors* ]]; then add MEDIUM "$url" frame-protection "no X-Frame-Options nor CSP frame-ancestors"; fi
  [ "$(hdr x-content-type-options | tr '[:upper:]' '[:lower:]')" = nosniff ] || add MEDIUM "$url" x-content-type-options "missing or not nosniff"
  [ -n "$(hdr referrer-policy)" ] || add LOW "$url" referrer-policy "missing"
  case "$url" in https://*) [ -n "$(hdr strict-transport-security)" ] || add HIGH "$url" strict-transport-security "missing on HTTPS" ;; esac
  server=$(hdr server)
  if [[ "$server" =~ [0-9] ]]; then add LOW "$url" server-version "Server: $server"; fi
  if [[ "$csp" == *"'unsafe-eval'"* ]]; then add MEDIUM "$url" csp-unsafe-eval "script policy allows 'unsafe-eval'"; fi
done

for url in "$FRONTEND_URL/api/auth/tenants/public/branding" "$GATEWAY_URL/api/auth/tenants/public/branding"; do
  code=$(fetch "$url")
  [ -n "$code" ] || { add HIGH "$url" unreachable "no HTTP response"; continue; }
  [ "$(hdr x-content-type-options | tr '[:upper:]' '[:lower:]')" = nosniff ] || add MEDIUM "$url" x-content-type-options "missing on API response"
  case "$url" in https://*) [ -n "$(hdr strict-transport-security)" ] || add HIGH "$url" strict-transport-security "missing on HTTPS" ;; esac
done

EVIL=https://evil.example
for url in "$GATEWAY_URL/api/auth/tenants/public/branding" "$GATEWAY_URL/api/auth/me"; do
  fetch "$url" -H "Origin: $EVIL" >/dev/null
  acao=$(hdr access-control-allow-origin)
  if [ "$acao" = "$EVIL" ] || { [ "$acao" = "*" ] && [ "$(hdr access-control-allow-credentials)" = true ]; }; then
    add HIGH "$url" cors-origin-reflection "Access-Control-Allow-Origin: $acao"
  fi
done

for base in "$GATEWAY_URL" "$GATEWAY_URL/api/auth" "$GATEWAY_URL/api/registry" "$GATEWAY_URL/api/core" "$FRONTEND_URL/api/auth"; do
  for ep in env heapdump threaddump configprops beans mappings loggers metrics prometheus shutdown; do
    code=$(fetch "$base/actuator/$ep")
    case "$code" in 200|204) add HIGH "$base/actuator/$ep" actuator-exposed "HTTP $code" ;; esac
  done
done

jq -s '.' "$FINDINGS" >"$REPORT"
[ -s "$FINDINGS" ] || info "no findings"
MIN=$(sev_rank "$SEVERITY")
COUNT=$(jq --argjson min "$MIN" 'def rank: if . == "CRITICAL" then 4 elif . == "HIGH" then 3 elif . == "MEDIUM" then 2 else 1 end;
  [.[] | select((.severity | rank) >= $min)] | length' "$REPORT")
finish headers "$COUNT" "$REPORT"
