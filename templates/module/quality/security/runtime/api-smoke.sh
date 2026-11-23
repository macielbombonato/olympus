#!/usr/bin/env bash
# Smoke test de segurança da API do módulo via gateway Olympus:
#   1. Manifest público (/.well-known/module-manifest) retorna 200 e chave correta
#   2. Rota protegida rejeita ausência de JWT, JWT inválido e JWT alg=none com 401
#   3. Usuário autenticado sem permissão do módulo recebe 403
#   4. Isolamento entre tenants: cria tenant temporário B, faz switch-tenant, cria dado em A (se configurado)
#      e garante que B nunca enxerga dados de A; limpa usuário e tenant temporários ao final.
set -uo pipefail
# shellcheck source=lib.sh
. "$(dirname "$0")/lib.sh"
validate_severity; require_cmd curl; require_cmd jq
OUT=$(runtime_report_dir api-smoke)
REPORT="$OUT/api-smoke.txt"
: >"$REPORT"
step "API smoke do módulo — $MODULE_GATEWAY_BASE$MODULE_SMOKE_PATH"

BODY="$(mktemp)"
C=("${CURL[@]}" -m 15)
FAILS=0
TEMP_USER_ID=""
TEMP_TENANT_B=""
ROOT_TOKEN=""

# shellcheck disable=SC2329 # invoked through `trap cleanup EXIT`
cleanup() {
  if [ -n "$ROOT_TOKEN" ]; then
    [ -z "$TEMP_USER_ID" ] || "${C[@]}" -H "Authorization: Bearer $ROOT_TOKEN" -o /dev/null -X DELETE "$GATEWAY_URL/api/auth/users/$TEMP_USER_ID" || true
    [ -z "$TEMP_TENANT_B" ] || "${C[@]}" -H "Authorization: Bearer $ROOT_TOKEN" -o /dev/null -X DELETE "$GATEWAY_URL/api/auth/tenants/$TEMP_TENANT_B" || true
  fi
  rm -f "$BODY"
}
trap cleanup EXIT

log() { printf '%s\n' "$*" | tee -a "$REPORT"; }
pass() { log "    PASS $1"; }
fail() { log "    FAIL $1"; FAILS=$((FAILS + 1)); }
status() { "${C[@]}" -o "$BODY" -w '%{http_code}' "$@"; }
expect() { if [ "$2" = "$3" ]; then pass "$1 ($3)"; else fail "$1: esperado $2, recebido $3"; fi; }

log "1. Manifest público via gateway"
code="$(status "$MODULE_GATEWAY_BASE/.well-known/module-manifest")"
expect "GET /.well-known/module-manifest" 200 "$code"
if [ "$code" = 200 ]; then
  mkey="$(jq -r '.key // empty' "$BODY")"
  if [ "$mkey" = "$MODULE_KEY" ]; then pass "manifest.key == $MODULE_KEY"; else fail "manifest.key='$mkey' != '$MODULE_KEY'"; fi
fi

log "2. JWT obrigatório (401 sem token, token inválido e alg=none)"
b64url() { base64 | tr -d '=\n' | tr '/+' '_-'; }
NONE_TOKEN="$(printf '{"alg":"none","typ":"JWT"}' | b64url).$(printf '{"sub":"rootuser","root":true,"iss":"olympus","exp":4102444800}' | b64url)."
TARGET="$MODULE_GATEWAY_BASE$MODULE_SMOKE_PATH"
expect "GET sem token" 401 "$(status "$TARGET")"
expect "GET com JWT inválido" 401 "$(status -H 'Authorization: Bearer not-a-jwt' "$TARGET")"
expect "GET com alg=none" 401 "$(status -H "Authorization: Bearer $NONE_TOKEN" "$TARGET")"

log "3. Autorização (403 sem permissão) e isolamento entre tenants"
if ! ROOT_TOKEN=$(scan_token); then
  fail "login com ${OLYMPUS_SCAN_USER:-<não definido>} (quality/security/runtime/.env)"
else
  AUTH_ROOT=(-H "Authorization: Bearer $ROOT_TOKEN")
  SUFFIX="$RANDOM$RANDOM"
  UNPRIV_USER="secunpriv$SUFFIX"
  UNPRIV_PASS="SecSmoke#${SUFFIX}Aa"
  TEMP_USER_ID="$("${C[@]}" "${AUTH_ROOT[@]}" -H 'Content-Type: application/json' \
    -d "{\"username\":\"$UNPRIV_USER\",\"name\":\"Sec Smoke\",\"email\":\"$UNPRIV_USER@olympus.local\",\"password\":\"$UNPRIV_PASS\",\"enabled\":true,\"groupIds\":[],\"permissionKeys\":[]}" \
    "$GATEWAY_URL/api/auth/users" | jq -r '.id // empty')"
  if [ -n "$TEMP_USER_ID" ]; then
    UNPRIV_TOKEN="$("${C[@]}" -H 'Content-Type: application/json' \
      -d "{\"username\":\"$UNPRIV_USER\",\"password\":\"$UNPRIV_PASS\"}" \
      "$GATEWAY_URL/api/auth/auth/login" | jq -r '.accessToken // empty')"
    if [ -n "$UNPRIV_TOKEN" ]; then
      expect "GET sem permissão do módulo retorna 403" 403 "$(status -H "Authorization: Bearer $UNPRIV_TOKEN" "$TARGET")"
    else
      fail "login do usuário temporário sem permissões"
    fi
  else
    fail "criação de usuário temporário para teste de 403"
  fi

  expect "GET com rootuser autorizado retorna 200" 200 "$(status "${AUTH_ROOT[@]}" "$TARGET")"

  if [ -n "$MODULE_SMOKE_CREATE_JSON" ]; then
    CREATED_CODE="$(status "${AUTH_ROOT[@]}" -H 'Content-Type: application/json' -d "$MODULE_SMOKE_CREATE_JSON" "$TARGET")"
    if [ "$CREATED_CODE" = 200 ] || [ "$CREATED_CODE" = 201 ]; then
      pass "POST no tenant A ($CREATED_CODE)"
      CREATED_ID="$(jq -r '.id // empty' "$BODY")"
      TEMP_TENANT_B="$("${C[@]}" "${AUTH_ROOT[@]}" -H 'Content-Type: application/json' \
        -d "{\"key\":\"modsmoke-$SUFFIX\",\"name\":\"Module Smoke $SUFFIX\"}" \
        "$GATEWAY_URL/api/auth/tenants" | jq -r '.id // empty')"
      if [ -n "$TEMP_TENANT_B" ]; then
        TOKEN_B="$("${C[@]}" "${AUTH_ROOT[@]}" -H 'Content-Type: application/json' \
          -d "{\"tenantId\":\"$TEMP_TENANT_B\"}" \
          "$GATEWAY_URL/api/auth/auth/switch-tenant" | jq -r '.accessToken // empty')"
        if [ -n "$TOKEN_B" ]; then
          expect "GET no tenant B retorna 200" 200 "$(status -H "Authorization: Bearer $TOKEN_B" "$TARGET")"
          if [ -n "$CREATED_ID" ] && grep -q "$CREATED_ID" "$BODY"; then
            fail "tenant B enxergou registro $CREATED_ID do tenant A!"
          else
            pass "tenant B não enxergou registro do tenant A"
          fi
        else
          fail "switch-tenant para tenant B"
        fi
      else
        fail "criação do tenant temporário B"
      fi
    else
      fail "POST no tenant A falhou ($CREATED_CODE)"
    fi
  fi
fi

COUNT=0
[ "$(sev_rank "$SEVERITY")" -le 3 ] && COUNT=$FAILS
finish api-smoke "$COUNT" "$REPORT"
