# shellcheck shell=bash
# Helpers compartilhados pelos scripts DAST/runtime do módulo (source, nunca execute).
# shellcheck source=../../lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../../lib/common.sh"
RUNTIME_DIR="$QUALITY_ROOT/security/runtime"
load_env_file "$RUNTIME_DIR/.env"
SEVERITY="$(printf '%s' "${SEVERITY:-HIGH}" | tr '[:lower:]' '[:upper:]')"

MODULE_KEY=${MODULE_KEY:-example}
MODULE_ROUTE_PREFIX=${MODULE_ROUTE_PREFIX:-example}
MODULE_CONTAINER=${MODULE_CONTAINER:-example-module}
MODULE_DB_CONTAINER=${MODULE_DB_CONTAINER:-example-db}
MODULE_SMOKE_PATH=${MODULE_SMOKE_PATH:-/tasks}
MODULE_SMOKE_CREATE_JSON=${MODULE_SMOKE_CREATE_JSON:-}
GATEWAY_URL=${GATEWAY_URL:-http://localhost:8088}

to_docker_url() { printf '%s' "$1" | sed -E 's#://(localhost|127\.0\.0\.1)([:/]|$)#://host.docker.internal\2#'; }
GATEWAY_URL_DOCKER=${GATEWAY_URL_DOCKER:-$(to_docker_url "$GATEWAY_URL")}
MODULE_GATEWAY_BASE="$GATEWAY_URL/api/modules/$MODULE_ROUTE_PREFIX"
MODULE_GATEWAY_DOCKER_BASE="$GATEWAY_URL_DOCKER/api/modules/$MODULE_ROUTE_PREFIX"
RUNTIME_REPORTS_DIR="$REPORTS_DIR/runtime"

export MODULE_KEY MODULE_ROUTE_PREFIX MODULE_CONTAINER MODULE_DB_CONTAINER
export MODULE_SMOKE_PATH MODULE_SMOKE_CREATE_JSON
export GATEWAY_URL GATEWAY_URL_DOCKER MODULE_GATEWAY_BASE MODULE_GATEWAY_DOCKER_BASE
export RUNTIME_REPORTS_DIR ZAP_IMAGE NUCLEI_IMAGE

runtime_report_dir() {
  local d="$RUNTIME_REPORTS_DIR/$1"
  mkdir -p "$d"
  chmod 0777 "$d" 2>/dev/null || true
  echo "$d"
}

tool_compose() {
  docker compose -f "$RUNTIME_DIR/docker-compose.yml" --project-directory "$RUNTIME_DIR" "$@"
}

require_stack() {
  "${CURL[@]}" -m 10 -o /dev/null "$GATEWAY_URL/actuator/health" 2>/dev/null \
    || { err "gateway inacessível em $GATEWAY_URL — suba a plataforma Olympus antes"; exit 2; }
  "${CURL[@]}" -m 10 -o /dev/null "$MODULE_GATEWAY_BASE/.well-known/module-manifest" 2>/dev/null \
    || { err "módulo '$MODULE_KEY' inacessível via gateway em $MODULE_GATEWAY_BASE/.well-known/module-manifest (já foi registrado na UI?)"; exit 2; }
}

scan_token() {
  [ -n "${OLYMPUS_SCAN_USER:-}" ] && [ -n "${OLYMPUS_SCAN_PASSWORD:-}" ] \
    || { err "defina OLYMPUS_SCAN_USER / OLYMPUS_SCAN_PASSWORD (cp quality/security/runtime/.env.example quality/security/runtime/.env)"; return 2; }
  local body token
  body=$(jq -n --arg u "$OLYMPUS_SCAN_USER" --arg p "$OLYMPUS_SCAN_PASSWORD" --arg t "${OLYMPUS_SCAN_TENANT:-}" \
    '{username: $u, password: $p} + (if $t == "" then {} else {tenant: $t} end)')
  token=$("${CURL[@]}" -m 15 -H 'Content-Type: application/json' -d "$body" "$GATEWAY_URL/api/auth/auth/login" | jq -r '.accessToken // empty')
  [ -n "$token" ] || { err "falha no login como $OLYMPUS_SCAN_USER em $GATEWAY_URL/api/auth/auth/login"; return 2; }
  printf '%s' "$token"
}

host_of() { printf '%s' "$1" | sed -E 's#^[a-z]+://([^/:]+).*#\1#'; }
