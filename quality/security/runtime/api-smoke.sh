#!/usr/bin/env bash
# API security assertions against the RUNNING stack (curl + jq, no Docker). Every check runs; each failure is a
# HIGH finding. Security headers and actuator exposure are covered by headers-check.sh, container hardening by
# containers.sh.
#   1. /internal/** is blocked at the gateway (also with a spoofed X-Internal-Key)
#   2. a JWT is required on protected routes: missing, garbage and alg=none tokens -> 401
#   3. cross-tenant isolation: creates a throw-away tenant (as $OLYMPUS_SCAN_USER, root), uploads a private file
#      and a custom field in the current tenant, checks the second tenant sees neither, then deletes that tenant
#      (writes test data — local stack only)
# Report: quality/reports/runtime/api-smoke/api-smoke.txt
set -uo pipefail
. "$(dirname "$0")/lib.sh"
validate_severity; require_cmd curl; require_cmd jq
OUT=$(runtime_report_dir api-smoke)
REPORT="$OUT/api-smoke.txt"
: >"$REPORT"
step "API security smoke — $GATEWAY_URL"

BODY="$(mktemp)"; trap 'rm -f "$BODY" "$BODY.txt"' EXIT
C=("${CURL[@]}" -m 15)
FAILS=0
log() { printf '%s\n' "$*" | tee -a "$REPORT"; }
pass() { log "    PASS $1"; }
fail() { log "    FAIL $1"; FAILS=$((FAILS + 1)); }
status() { "${C[@]}" -o "$BODY" -w '%{http_code}' "$@"; }
expect() { if [ "$2" = "$3" ]; then pass "$1 ($3)"; else fail "$1: expected $2, got $3"; fi; }

log "1. /internal is blocked at the gateway"
for path in api/registry/internal/routes api/auth/internal/users api/core/internal/audit; do
  expect "/$path" 404 "$(status "$GATEWAY_URL/$path")"
  expect "/$path with spoofed X-Internal-Key" 404 \
    "$(status -H 'X-Internal-Key: dev-internal-key-change-me' "$GATEWAY_URL/$path")"
done

log "2. JWT required on protected routes"
b64url() { base64 | tr -d '=\n' | tr '/+' '_-'; }
NONE_TOKEN="$(printf '{"alg":"none","typ":"JWT"}' | b64url).$(printf '{"sub":"rootuser","root":true,"iss":"olympus","exp":4102444800}' | b64url)."
for path in api/auth/me api/auth/users api/auth/tenants api/registry/modules api/core/audit api/core/custom-fields; do
  expect "GET /$path without token" 401 "$(status "$GATEWAY_URL/$path")"
  expect "GET /$path with garbage token" 401 "$(status -H 'Authorization: Bearer not-a-jwt' "$GATEWAY_URL/$path")"
  expect "GET /$path with alg=none token" 401 "$(status -H "Authorization: Bearer $NONE_TOKEN" "$GATEWAY_URL/$path")"
done

log "3. Cross-tenant isolation"
if ! TOKEN_A=$(scan_token); then
  fail "login as ${OLYMPUS_SCAN_USER:-<unset>} (quality/security/runtime/.env)"
else
  A=(-H "Authorization: Bearer $TOKEN_A")
  SUFFIX="$RANDOM$RANDOM"
  TENANT_B="$("${C[@]}" "${A[@]}" -H 'Content-Type: application/json' \
    -d "{\"key\":\"secsmoke-$SUFFIX\",\"name\":\"Security smoke $SUFFIX\"}" "$GATEWAY_URL/api/auth/tenants" | jq -r '.id // empty')"
  if [ -n "$TENANT_B" ]; then pass "tenant B created"; else fail "create tenant B"; fi
  printf 'olympus-private' >"$BODY.txt"
  FILE_A="$("${C[@]}" "${A[@]}" -F "file=@$BODY.txt;type=text/plain" -F entity=security-smoke -F "entityId=$SUFFIX" \
    -F publicRead=false "$GATEWAY_URL/api/core/files" | jq -r '.id // empty')"
  FIELD_A="secsmoke$SUFFIX"
  "${C[@]}" "${A[@]}" -o /dev/null -H 'Content-Type: application/json' \
    -d "{\"name\":\"$FIELD_A\",\"label\":\"Smoke\",\"type\":\"TEXT\",\"required\":false,\"sortOrder\":1}" \
    "$GATEWAY_URL/api/core/custom-fields"
  TOKEN_B=""
  [ -z "$TENANT_B" ] || TOKEN_B="$("${C[@]}" "${A[@]}" -H 'Content-Type: application/json' -d "{\"tenantId\":\"$TENANT_B\"}" \
    "$GATEWAY_URL/api/auth/auth/switch-tenant" | jq -r '.accessToken // empty')"
  if [ -z "$TOKEN_B" ]; then
    fail "switch to tenant B"
  else
    B=(-H "Authorization: Bearer $TOKEN_B")
    if [ -n "$FILE_A" ]; then
      code="$(status "${B[@]}" "$GATEWAY_URL/api/core/files/$FILE_A/content")"
      if [[ "$code" =~ ^(403|404)$ ]]; then pass "tenant B cannot read tenant A's private file ($code)"
      else fail "tenant B read tenant A's private file ($code)"; fi
      expect "private file without token" 401 "$(status "$GATEWAY_URL/api/core/files/$FILE_A/content")"
    else
      fail "upload private file in tenant A"
    fi
    expect "tenant B lists custom fields" 200 "$(status "${B[@]}" "$GATEWAY_URL/api/core/custom-fields")"
    if grep -q "$FIELD_A" "$BODY"; then fail "tenant B sees tenant A's custom field"
    else pass "tenant B does not see tenant A's custom field"; fi
  fi
  [ -z "$TENANT_B" ] || "${C[@]}" "${A[@]}" -o /dev/null -X DELETE "$GATEWAY_URL/api/auth/tenants/$TENANT_B" || true
fi

COUNT=0
[ "$(sev_rank "$SEVERITY")" -le 3 ] && COUNT=$FAILS
finish api-smoke "$COUNT" "$REPORT"
