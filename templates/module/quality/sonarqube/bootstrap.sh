#!/usr/bin/env bash
# Setup idempotente do projeto no SonarQube (lê SONAR_HOST_PORT e credenciais de quality/sonarqube/.env).
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
SONAR_DIR="$QUALITY_ROOT/sonarqube"
load_env_file "$SONAR_DIR/.env"

SONAR_HOST_URL=${SONAR_HOST_URL:-http://localhost:${SONAR_HOST_PORT:-9010}}
SONAR_ADMIN_PASSWORD=${SONAR_ADMIN_PASSWORD:-}
SONAR_PROJECT_KEY=${SONAR_PROJECT_KEY:-olympus-example}
SONAR_PROJECT_NAME=${SONAR_PROJECT_NAME:-Olympus module example}
SONAR_COVERAGE_MIN=${SONAR_COVERAGE_MIN:-90}
GATE_NAME=${SONAR_GATE_NAME:-OlympusModule}
TOKEN_FILE="$SONAR_DIR/.token"
TIMEOUT=600

[ -n "$SONAR_ADMIN_PASSWORD" ] || { err "defina SONAR_ADMIN_PASSWORD (veja quality/sonarqube/.env.example)"; exit 2; }
require_cmd curl; require_cmd jq
BODY=$(mktemp); trap 'rm -f "$BODY"' EXIT
AUTH="admin:$SONAR_ADMIN_PASSWORD"

api() {
  local method=$1 path=$2; shift 2
  "${CURL[@]}" -m 30 -u "$AUTH" -o "$BODY" -w '%{http_code}' -X "$method" "$SONAR_HOST_URL$path" "$@" || echo 000
}

step "Aguardando SonarQube em $SONAR_HOST_URL"
deadline=$(( $(date +%s) + TIMEOUT ))
until [ "$("${CURL[@]}" -m 5 "$SONAR_HOST_URL/api/system/status" 2>/dev/null | jq -r .status 2>/dev/null)" = UP ]; do
  [ "$(date +%s)" -lt "$deadline" ] || { err "SonarQube não subiu após ${TIMEOUT}s"; exit 2; }
  sleep 5
done

if [ "$(api GET /api/authentication/validate)" != 200 ] || [ "$(jq -r .valid "$BODY")" != true ]; then
  code=$("${CURL[@]}" -m 30 -u admin:admin -o "$BODY" -w '%{http_code}' -X POST "$SONAR_HOST_URL/api/users/change_password" \
    --data-urlencode login=admin --data-urlencode previousPassword=admin --data-urlencode "password=$SONAR_ADMIN_PASSWORD" || echo 000)
  case "$code" in 204|200) info "senha admin inicial alterada" ;; *) err "erro ao alterar senha admin (HTTP $code)"; exit 2 ;; esac
fi

api GET "/api/projects/search?projects=$SONAR_PROJECT_KEY" >/dev/null
if [ "$(jq -r '.paging.total // 0' "$BODY")" = 0 ]; then
  code=$(api POST /api/projects/create --data-urlencode "project=$SONAR_PROJECT_KEY" \
    --data-urlencode "name=$SONAR_PROJECT_NAME" --data-urlencode mainBranch=main)
  [ "$code" = 200 ] || { err "falha ao criar projeto $SONAR_PROJECT_KEY (HTTP $code)"; exit 2; }
  info "projeto $SONAR_PROJECT_KEY criado"
fi

if [ "$(api GET "/api/qualitygates/show?name=$(jq -rn --arg n "$GATE_NAME" '$n|@uri')")" != 200 ]; then
  code=$(api POST /api/qualitygates/create --data-urlencode "name=$GATE_NAME")
  [ "$code" = 200 ] || { err "falha ao criar quality gate $GATE_NAME (HTTP $code)"; exit 2; }
  api POST /api/qualitygates/create_condition --data-urlencode "gateName=$GATE_NAME" \
    --data-urlencode metric=coverage --data-urlencode op=LT --data-urlencode "error=$SONAR_COVERAGE_MIN" >/dev/null || true
  api POST /api/qualitygates/create_condition --data-urlencode "gateName=$GATE_NAME" \
    --data-urlencode metric=new_coverage --data-urlencode op=LT --data-urlencode "error=$SONAR_COVERAGE_MIN" >/dev/null || true
fi
api POST /api/qualitygates/select --data-urlencode "gateName=$GATE_NAME" --data-urlencode "projectKey=$SONAR_PROJECT_KEY" >/dev/null || true

if [ ! -s "$TOKEN_FILE" ]; then
  code=$(api POST /api/user_tokens/generate --data-urlencode "name=${SONAR_PROJECT_KEY}-$(date +%Y%m%d%H%M%S)" \
    --data-urlencode type=GLOBAL_ANALYSIS_TOKEN)
  [ "$code" = 200 ] || { err "erro ao gerar token Sonar (HTTP $code)"; exit 2; }
  (umask 077; jq -r .token "$BODY" >"$TOKEN_FILE")
  info "token salvo em quality/sonarqube/.token"
fi
info "SonarQube pronto em $SONAR_HOST_URL/dashboard?id=$SONAR_PROJECT_KEY"
