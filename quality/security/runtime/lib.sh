# shellcheck shell=bash
# Shared helpers for the run-time security scripts (source it).
# shellcheck source=../../lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../../lib/common.sh"
RUNTIME_DIR="$QUALITY_ROOT/security/runtime"
load_env_file "$RUNTIME_DIR/.env"
SEVERITY="$(printf '%s' "${SEVERITY:-HIGH}" | tr '[:lower:]' '[:upper:]')"

FRONTEND_URL=${FRONTEND_URL:-http://localhost:${OLYMPUS_HTTP_PORT:-3000}}
GATEWAY_URL=${GATEWAY_URL:-http://localhost:${OLYMPUS_GATEWAY_PORT:-8088}}
to_docker_url() { printf '%s' "$1" | sed -E 's#://(localhost|127\.0\.0\.1)([:/]|$)#://host.docker.internal\2#'; }
FRONTEND_URL_DOCKER=${FRONTEND_URL_DOCKER:-$(to_docker_url "$FRONTEND_URL")}
GATEWAY_URL_DOCKER=${GATEWAY_URL_DOCKER:-$(to_docker_url "$GATEWAY_URL")}
RUNTIME_REPORTS_DIR="$REPORTS_DIR/runtime"
export FRONTEND_URL GATEWAY_URL FRONTEND_URL_DOCKER GATEWAY_URL_DOCKER RUNTIME_REPORTS_DIR
export ZAP_IMAGE NUCLEI_IMAGE NIKTO_IMAGE FFUF_IMAGE SQLMAP_PYTHON_IMAGE SQLMAP_VERSION

runtime_report_dir() { # runtime_report_dir <tool> — world-writable: scanner images run as non-root users
  local d="$RUNTIME_REPORTS_DIR/$1"; mkdir -p "$d"; chmod 0777 "$d" 2>/dev/null || true; echo "$d"
}

tool_compose() { # tool_compose run --rm <service> args...
  docker compose -f "$RUNTIME_DIR/docker-compose.yml" --project-directory "$RUNTIME_DIR" "$@"
}

require_stack() {
  "${CURL[@]}" -m 10 -o /dev/null "$FRONTEND_URL/healthz" 2>/dev/null \
    || { err "frontend not reachable at $FRONTEND_URL — start the platform: docker compose up -d --build"; exit 2; }
  "${CURL[@]}" -m 10 -o /dev/null "$GATEWAY_URL/actuator/health" 2>/dev/null \
    || { err "gateway not reachable at $GATEWAY_URL"; exit 2; }
  docker network inspect olympus-net >/dev/null 2>&1 \
    || { err "docker network olympus-net not found — is the platform running?"; exit 2; }
}

# Logs in as the configured scan user and prints the access token (JWT). Credentials only from env/.env.
scan_token() {
  [ -n "${OLYMPUS_SCAN_USER:-}" ] && [ -n "${OLYMPUS_SCAN_PASSWORD:-}" ] \
    || { err "set OLYMPUS_SCAN_USER / OLYMPUS_SCAN_PASSWORD (cp quality/security/runtime/.env.example quality/security/runtime/.env)"; return 2; }
  local body token
  body=$(jq -n --arg u "$OLYMPUS_SCAN_USER" --arg p "$OLYMPUS_SCAN_PASSWORD" --arg t "${OLYMPUS_SCAN_TENANT:-}" \
    '{username: $u, password: $p} + (if $t == "" then {} else {tenant: $t} end)')
  token=$("${CURL[@]}" -m 15 -H 'Content-Type: application/json' -d "$body" "$GATEWAY_URL/api/auth/auth/login" | jq -r '.accessToken // empty')
  [ -n "$token" ] || { err "login as $OLYMPUS_SCAN_USER failed at $GATEWAY_URL/api/auth/auth/login"; return 2; }
  printf '%s' "$token"
}

host_of() { printf '%s' "$1" | sed -E 's#^[a-z]+://([^/:]+).*#\1#'; }
