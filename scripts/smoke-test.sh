#!/usr/bin/env bash
# End-to-end smoke test of the plug-in flow, through the gateway only.
#   GATEWAY=http://localhost:8088 MODULE_URL=http://example-module:8090 ./scripts/smoke-test.sh
# Requires: curl, jq. Defaults match `docker compose up` (+ the example module joined to olympus-net).
set -euo pipefail

GATEWAY=${GATEWAY:-http://localhost:${OLYMPUS_GATEWAY_PORT:-8088}}
MODULE_URL=${MODULE_URL:-http://example-module:8090}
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

echo "4. Register the example module from its manifest ($MODULE_URL)"
EXISTING=$("${CURL[@]}" "${AUTH[@]}" "$GATEWAY/api/registry/modules" | jq -r '.[]|select(.key=="example")|.id')
if [ -n "$EXISTING" ]; then
  "${CURL[@]}" "${AUTH[@]}" -X DELETE "$GATEWAY/api/registry/modules/$EXISTING" >/dev/null
  pass "removed previous registration"
fi
PREVIEW=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' -d "{\"baseUrl\":\"$MODULE_URL\"}" \
  "$GATEWAY/api/registry/modules/manifest-preview")
[ "$(jq -r .key <<<"$PREVIEW")" = example ] && pass "manifest preview: $(jq -c '[.permissions[].key]' <<<"$PREVIEW")" || fail "preview: $PREVIEW"
MOD=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"baseUrl\":\"$MODULE_URL\",\"importManifest\":true,\"enabled\":true}" "$GATEWAY/api/registry/modules")
MOD_ID=$(jq -r .id <<<"$MOD"); [ "$MOD_ID" != null ] && pass "registered module id $MOD_ID" || fail "register: $MOD"
HEALTH=$("${CURL[@]}" "${AUTH[@]}" -X POST "$GATEWAY/api/registry/modules/$MOD_ID/health-check" | jq -r .healthStatus)
[ "$HEALTH" = UP ] && pass "module health UP" || fail "module health: $HEALTH"

echo "5. Call the module through the gateway (dynamic route, no restart)"
for i in $(seq 1 20); do
  CODE=$(status "${AUTH[@]}" "$GATEWAY/api/modules/example/whoami"); [ "$CODE" = 200 ] && break; sleep 1
done
expect "GET /api/modules/example/whoami as root" 200 "$CODE"
expect "same call without token (gateway 401)" 401 "$(status "$GATEWAY/api/modules/example/whoami")"
expect "public manifest via gateway" 200 "$(status "$GATEWAY/api/modules/example/.well-known/module-manifest")"
expect "public UI via gateway" 200 "$(status "$GATEWAY/api/modules/example/ui/index.html")"
expect "POST task as root (bypass)" 201 "$(status "${AUTH[@]}" -H 'Content-Type: application/json' -d '{"title":"smoke"}' "$GATEWAY/api/modules/example/tasks")"
UI_MODS=$("${CURL[@]}" "${AUTH[@]}" "$GATEWAY/api/registry/ui/modules" | jq -r '[.[].key]|join(",")')
[[ "$UI_MODS" == *example* ]] && pass "sidebar modules: $UI_MODS" || fail "ui/modules: $UI_MODS"

echo "6. Permissions: group grant vs. no grant"
SUFFIX=$RANDOM
GROUP=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"name\":\"Task Readers $SUFFIX\",\"description\":\"smoke\",\"permissions\":[\"EXAMPLE_TASK_READ\"]}" "$GATEWAY/api/auth/groups")
GROUP_ID=$(jq -r .id <<<"$GROUP"); [ "$GROUP_ID" != null ] && pass "group with EXAMPLE_TASK_READ" || fail "group: $GROUP"
USER=$("${CURL[@]}" "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"username\":\"reader$SUFFIX\",\"name\":\"Reader $SUFFIX\",\"email\":\"reader$SUFFIX@olympus.local\",\"password\":\"Reader#12345\",\"groupIds\":[\"$GROUP_ID\"],\"permissions\":[\"USER_LIST\",\"GROUP_EDIT\"]}" \
  "$GATEWAY/api/auth/users")
[ "$(jq -r .id <<<"$USER")" != null ] && pass "user reader$SUFFIX (effective: $(jq -c .effectivePermissions <<<"$USER"))" || fail "user: $USER"
RTOKEN=$("${CURL[@]}" -H 'Content-Type: application/json' -d "{\"username\":\"reader$SUFFIX\",\"password\":\"Reader#12345\"}" \
  "$GATEWAY/api/auth/auth/login" | jq -r .accessToken)
R=(-H "Authorization: Bearer $RTOKEN")
expect "reader GET tasks (group grant)" 200 "$(status "${R[@]}" "$GATEWAY/api/modules/example/tasks")"
expect "reader POST task (no WRITE)" 403 "$(status "${R[@]}" -H 'Content-Type: application/json' -d '{"title":"x"}' "$GATEWAY/api/modules/example/tasks")"
expect "reader GET users (direct grant)" 200 "$(status "${R[@]}" "$GATEWAY/api/auth/users")"
expect "reader GET tenants (no grant)" 403 "$(status "${R[@]}" "$GATEWAY/api/auth/tenants")"
ESCALATE=$(jq -nc --arg n "Task Readers $SUFFIX" '{name:$n,description:"smoke",permissions:["EXAMPLE_TASK_READ","MODULE_MANAGE"]}')
SAME=$(jq -nc --arg n "Task Readers $SUFFIX" '{name:$n,description:"smoke",permissions:["EXAMPLE_TASK_READ"]}')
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
