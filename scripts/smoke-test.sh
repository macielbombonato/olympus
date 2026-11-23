#!/usr/bin/env bash
# End-to-end smoke test of the plug-in flow, through the gateway only.
#   GATEWAY=http://localhost:8088 MODULE_KEY=example MODULE_URL=http://example-module:8090 ./scripts/smoke-test.sh
# Requires: curl, jq. Defaults match `docker compose up`. The module steps need a module generated from
# templates/module (`./scripts/new-module.sh <dest> <key>`) running on olympus-net; when MODULE_URL does not serve
# a manifest with key MODULE_KEY they are skipped and only the platform checks run.
# Ends with the API security assertions (quality/security/runtime/api-smoke.sh) unless SKIP_SECURITY=1.
set -euo pipefail

GATEWAY=${GATEWAY:-http://localhost:${OLYMPUS_GATEWAY_PORT:-8088}}
MODULE_KEY=${MODULE_KEY:-example}
MODULE_URL=${MODULE_URL:-http://$MODULE_KEY-module:8090}
MODULE_PERM_PREFIX=$(printf '%s' "$MODULE_KEY" | tr 'a-z-' 'A-Z_')
ROOT_USER=${ROOT_USER:-rootuser}
ROOT_PASSWORD=${OLYMPUS_ROOT_PASSWORD:-Olympus#Dev2026}
CURL=(curl -sS --noproxy '*' -m 15)

BODY=$(mktemp); trap 'rm -f "$BODY"' EXIT
pass() { printf '  \033[32mPASS\033[0m %s\n' "$1"; }
fail() { printf '  \033[31mFAIL\033[0m %s\n' "$1"; exit 1; }
expect() { # expect <label> <expected-status> <actual-status>
  [ "$2" = "$3" ] && pass "$1 ($3)" || fail "$1: expected $2, got $3 — $(head -c 300 "$BODY")"
}
status() { "${CURL[@]}" -o "$BODY" -w '%{http_code}' "$@"; }

echo "1. Login as $ROOT_USER"
LOGIN=$("${CURL[@]}" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$ROOT_USER\",\"password\":\"$ROOT_PASSWORD\"}" "$GATEWAY/api/auth/auth/login")
ACCESS=$(jq -r .accessToken <<<"$LOGIN"); REFRESH=$(jq -r .refreshToken <<<"$LOGIN")
[ "$ACCESS" != null ] && pass "got access + refresh token (root=$(jq -r .user.root <<<"$LOGIN"))" || fail "login: $LOGIN"
AUTH=(-H "Authorization: Bearer $ACCESS")

echo "2. JWKS and token validation"
KID=$("${CURL[@]}" "$GATEWAY/api/auth/.well-known/jwks.json" | jq -r '.keys[0].kid')
[ -n "$KID" ] && [ "$KID" != null ] && pass "JWKS exposes kid $KID" || fail "JWKS"
expect "GET /me with token" 200 "$(status "${AUTH[@]}" "$GATEWAY/api/auth/me")"
expect "GET /me without token" 401 "$(status "$GATEWAY/api/auth/me")"

echo "3. List modules / permission catalog"
expect "GET registry/modules" 200 "$(status "${AUTH[@]}" "$GATEWAY/api/registry/modules")"
CORE_PERMS=$("${CURL[@]}" "${AUTH[@]}" "$GATEWAY/api/registry/permissions" | jq '[.[]|select(.source=="core")]|length')
[ "$CORE_PERMS" -gt 10 ] && pass "catalog has $CORE_PERMS core permissions" || fail "catalog"

echo "4. Register module '$MODULE_KEY' from its manifest ($MODULE_URL)"
PREVIEW=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' -d "{\"baseUrl\":\"$MODULE_URL\"}" \
  "$GATEWAY/api/registry/modules/manifest-preview" || true)
if [ "$(jq -r '.key? // empty' <<<"$PREVIEW" 2>/dev/null)" = "$MODULE_KEY" ]; then
  HAS_MODULE=1
  GROUP_PERM="${MODULE_PERM_PREFIX}_TASK_READ"
else
  HAS_MODULE=0
  GROUP_PERM=AUDIT_LIST
  printf '  \033[33mSKIP\033[0m module steps: no manifest with key %s at %s (create one with ./scripts/new-module.sh <dest> %s and start it on olympus-net)\n' \
    "$MODULE_KEY" "$MODULE_URL" "$MODULE_KEY"
fi

if [ "$HAS_MODULE" = 1 ]; then
EXISTING=$("${CURL[@]}" "${AUTH[@]}" "$GATEWAY/api/registry/modules" | jq -r --arg k "$MODULE_KEY" '.[]|select(.key==$k)|.id')
if [ -n "$EXISTING" ]; then
  "${CURL[@]}" "${AUTH[@]}" -X DELETE "$GATEWAY/api/registry/modules/$EXISTING" >/dev/null
  pass "removed previous registration"
fi
pass "manifest preview: $(jq -c '[.permissions[].key]' <<<"$PREVIEW")"
MOD=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"baseUrl\":\"$MODULE_URL\",\"importManifest\":true,\"enabled\":true}" "$GATEWAY/api/registry/modules")
MOD_ID=$(jq -r .id <<<"$MOD"); [ "$MOD_ID" != null ] && pass "registered module id $MOD_ID" || fail "register: $MOD"
HEALTH=$("${CURL[@]}" "${AUTH[@]}" -X POST "$GATEWAY/api/registry/modules/$MOD_ID/health-check" | jq -r .healthStatus)
[ "$HEALTH" = UP ] && pass "module health UP" || fail "module health: $HEALTH"

echo "5. Call the module through the gateway (dynamic route, no restart)"
for _ in $(seq 1 20); do
  CODE=$(status "${AUTH[@]}" "$GATEWAY/api/modules/$MODULE_KEY/whoami"); [ "$CODE" = 200 ] && break; sleep 1
done
expect "GET /api/modules/$MODULE_KEY/whoami as root" 200 "$CODE"
expect "same call without token (gateway 401)" 401 "$(status "$GATEWAY/api/modules/$MODULE_KEY/whoami")"
expect "public manifest via gateway" 200 "$(status "$GATEWAY/api/modules/$MODULE_KEY/.well-known/module-manifest")"
expect "public UI via gateway" 200 "$(status "$GATEWAY/api/modules/$MODULE_KEY/ui/index.html")"
expect "POST task as root (bypass)" 201 "$(status "${AUTH[@]}" -H 'Content-Type: application/json' -d '{"title":"smoke"}' "$GATEWAY/api/modules/$MODULE_KEY/tasks")"
UI_MODS=$("${CURL[@]}" "${AUTH[@]}" "$GATEWAY/api/registry/ui/modules" | jq -r '[.[].key]|join(",")')
[[ ",$UI_MODS," == *",$MODULE_KEY,"* ]] && pass "sidebar modules: $UI_MODS" || fail "ui/modules: $UI_MODS"
else
  echo "5. Call the module through the gateway — skipped (no module)"
fi

echo "6. Permissions: group grant vs. no grant"
SUFFIX=$RANDOM
GROUP=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Readers $SUFFIX\",\"description\":\"smoke\",\"permissions\":[\"$GROUP_PERM\"]}" "$GATEWAY/api/auth/groups")
GROUP_ID=$(jq -r .id <<<"$GROUP"); [ "$GROUP_ID" != null ] && pass "group with $GROUP_PERM" || fail "group: $GROUP"
USER=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"username\":\"reader$SUFFIX\",\"name\":\"Reader $SUFFIX\",\"email\":\"reader$SUFFIX@olympus.local\",\"password\":\"Reader#12345\",\"groupIds\":[\"$GROUP_ID\"],\"permissions\":[\"USER_LIST\",\"GROUP_EDIT\"]}" \
  "$GATEWAY/api/auth/users")
[ "$(jq -r .id <<<"$USER")" != null ] && pass "user reader$SUFFIX (effective: $(jq -c .effectivePermissions <<<"$USER"))" || fail "user: $USER"
RTOKEN=$("${CURL[@]}" -H 'Content-Type: application/json' -d "{\"username\":\"reader$SUFFIX\",\"password\":\"Reader#12345\"}" \
  "$GATEWAY/api/auth/auth/login" | jq -r .accessToken)
R=(-H "Authorization: Bearer $RTOKEN")
if [ "$HAS_MODULE" = 1 ]; then
  expect "reader GET tasks (group grant)" 200 "$(status "${R[@]}" "$GATEWAY/api/modules/$MODULE_KEY/tasks")"
  expect "reader POST task (no WRITE)" 403 "$(status "${R[@]}" -H 'Content-Type: application/json' -d '{"title":"x"}' "$GATEWAY/api/modules/$MODULE_KEY/tasks")"
else
  expect "reader GET audit (group grant)" 200 "$(status "${R[@]}" "$GATEWAY/api/core/audit")"
fi
expect "reader GET users (direct grant)" 200 "$(status "${R[@]}" "$GATEWAY/api/auth/users")"
expect "reader GET tenants (no grant)" 403 "$(status "${R[@]}" "$GATEWAY/api/auth/tenants")"
ESCALATE=$(jq -nc --arg n "Readers $SUFFIX" --arg p "$GROUP_PERM" '{name:$n,description:"smoke",permissions:[$p,"MODULE_MANAGE"]}')
SAME=$(jq -nc --arg n "Readers $SUFFIX" --arg p "$GROUP_PERM" '{name:$n,description:"smoke",permissions:[$p]}')
expect "reader cannot grant MODULE_MANAGE (escalation guard)" 403 \
  "$(status "${R[@]}" -X PUT -H 'Content-Type: application/json' -d "$ESCALATE" "$GATEWAY/api/auth/groups/$GROUP_ID")"
expect "reader may re-grant what they hold" 200 \
  "$(status "${R[@]}" -X PUT -H 'Content-Type: application/json' -d "$SAME" "$GATEWAY/api/auth/groups/$GROUP_ID")"

echo "7. Refresh rotation and reuse detection"
NEW=$("${CURL[@]}" -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$REFRESH\"}" "$GATEWAY/api/auth/auth/refresh")
NEW_REFRESH=$(jq -r .refreshToken <<<"$NEW"); [ "$NEW_REFRESH" != null ] && [ "$NEW_REFRESH" != "$REFRESH" ] && pass "refresh rotated" || fail "refresh: $NEW"
expect "reusing the old refresh token" 401 "$(status -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$REFRESH\"}" "$GATEWAY/api/auth/auth/refresh")"
expect "rotated token revoked with its family" 401 "$(status -H 'Content-Type: application/json' -d "{\"refreshToken\":\"$NEW_REFRESH\"}" "$GATEWAY/api/auth/auth/refresh")"

echo "8. Core services and internal paths"
expect "audit trail" 200 "$(status "${AUTH[@]}" "$GATEWAY/api/core/audit")"
[ "$(jq -r '.totalElements' "$BODY")" -gt 0 ] && pass "audit has events" || fail "audit is empty"
ME=$("${CURL[@]}" "${AUTH[@]}" "$GATEWAY/api/auth/me" | jq -r .id)
printf 'olympus' > "$BODY.png"
FILE=$("${CURL[@]}" "${AUTH[@]}" -F "file=@$BODY.png;type=image/png" -F entity=user -F "entityId=$ME" -F publicRead=true \
  "$GATEWAY/api/core/files"); rm -f "$BODY.png"
FILE_ID=$(jq -r .id <<<"$FILE"); [ "$FILE_ID" != null ] && pass "file upload" || fail "upload: $FILE"
expect "public file without token" 200 "$(status "$GATEWAY/api/core/files/$FILE_ID/content")"
FIELD=$(jq -nc --arg n "size$SUFFIX" '{name:$n,label:"Size",type:"SELECT",options:["S","M","L"],required:false,sortOrder:1}')
FIELD_ID=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' -d "$FIELD" "$GATEWAY/api/core/custom-fields" | jq -r .id)
[ "$FIELD_ID" != null ] && pass "custom field created" || fail "custom field"
GOOD=$(jq -nc --arg f "$FIELD_ID" '[{fieldId:$f,value:"M"}]')
BAD=$(jq -nc --arg f "$FIELD_ID" '[{fieldId:$f,value:"XXL"}]')
expect "custom field value" 200 \
  "$(status "${AUTH[@]}" -X PUT -H 'Content-Type: application/json' -d "$GOOD" "$GATEWAY/api/core/custom-fields/values/$ME")"
expect "custom field rejects unknown option" 400 \
  "$(status "${AUTH[@]}" -X PUT -H 'Content-Type: application/json' -d "$BAD" "$GATEWAY/api/core/custom-fields/values/$ME")"
expect "/internal blocked at the gateway" 404 "$(status "$GATEWAY/api/registry/internal/routes")"
echo "All smoke checks passed."

if [ "${SKIP_SECURITY:-0}" != 1 ]; then
  echo
  echo "9. API security assertions (quality/security/runtime/api-smoke.sh; SKIP_SECURITY=1 skips)"
  GATEWAY_URL="$GATEWAY" OLYMPUS_SCAN_USER="$ROOT_USER" OLYMPUS_SCAN_PASSWORD="$ROOT_PASSWORD" \
    "$(dirname "$0")/../quality/security/runtime/api-smoke.sh"
fi
