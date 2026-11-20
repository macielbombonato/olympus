#!/usr/bin/env bash
# One-time (idempotent) setup of the local SonarQube through its Web API:
#   1. waits for /api/system/status = UP
#   2. replaces the factory admin/admin password with $SONAR_ADMIN_PASSWORD
#   3. creates the projects olympus and olympus-frontend (plus olympus-<dir> for a module checked out under
#      modules/<dir>; modules generated from templates/module live in their own repos — analyze.sh --module PATH)
#   4. generates a global analysis token into quality/sonarqube/.token (gitignored, chmod 600)
#   5. creates the "Olympus" quality gate (coverage >= 90% new + overall, 0 new bugs/vulnerabilities,
#      100% hotspots reviewed) and assigns it to the projects
# Usage: quality/sonarqube/bootstrap.sh [--no-gate] [--default-gate] [--rotate-token] [--timeout SECONDS]
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
SONAR_DIR="$QUALITY_ROOT/sonarqube"
load_env_file "$SONAR_DIR/.env"

SONAR_HOST_URL=${SONAR_HOST_URL:-http://localhost:${SONAR_HOST_PORT:-9000}}
SONAR_ADMIN_PASSWORD=${SONAR_ADMIN_PASSWORD:-}
SONAR_COVERAGE_MIN=${SONAR_COVERAGE_MIN:-90}
TOKEN_FILE="$SONAR_DIR/.token"
GATE_NAME=${SONAR_GATE_NAME:-Olympus}
WITH_GATE=1 DEFAULT_GATE=0 ROTATE=0 TIMEOUT=600

while [ $# -gt 0 ]; do
  case "$1" in
    --no-gate) WITH_GATE=0 ;;
    --default-gate) DEFAULT_GATE=1 ;;
    --rotate-token) ROTATE=1 ;;
    --timeout) TIMEOUT=$2; shift ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) err "unknown option $1"; exit 2 ;;
  esac
  shift
done

[ -n "$SONAR_ADMIN_PASSWORD" ] || { err "set SONAR_ADMIN_PASSWORD (see quality/sonarqube/.env.example)"; exit 2; }
require_cmd curl; require_cmd jq

BODY=$(mktemp); trap 'rm -f "$BODY"' EXIT
AUTH="admin:$SONAR_ADMIN_PASSWORD"
# api <METHOD> <path> [--data-urlencode k=v ...] -> prints HTTP status, body in $BODY
api() {
  local method=$1 path=$2; shift 2
  "${CURL[@]}" -m 30 -u "$AUTH" -o "$BODY" -w '%{http_code}' -X "$method" "$SONAR_HOST_URL$path" "$@" || echo 000
}

step "Waiting for SonarQube at $SONAR_HOST_URL (timeout ${TIMEOUT}s)"
deadline=$(( $(date +%s) + TIMEOUT ))
until [ "$("${CURL[@]}" -m 5 "$SONAR_HOST_URL/api/system/status" 2>/dev/null | jq -r .status 2>/dev/null)" = UP ]; do
  [ "$(date +%s)" -lt "$deadline" ] || { err "SonarQube not UP after ${TIMEOUT}s"; exit 2; }
  sleep 5
done
info "status UP"

step "Admin password"
if [ "$(api GET /api/authentication/validate)" = 200 ] && [ "$(jq -r .valid "$BODY")" = true ]; then
  info "admin password already set"
else
  code=$("${CURL[@]}" -m 30 -u admin:admin -o "$BODY" -w '%{http_code}' -X POST "$SONAR_HOST_URL/api/users/change_password" \
    --data-urlencode login=admin --data-urlencode previousPassword=admin --data-urlencode "password=$SONAR_ADMIN_PASSWORD" || echo 000)
  case "$code" in
    204|200) info "changed factory password admin/admin" ;;
    *) err "could not change admin password (HTTP $code): $(head -c 300 "$BODY")"; exit 2 ;;
  esac
fi

PROJECTS=("olympus:Olympus platform (Java)" "olympus-frontend:Olympus frontend (TypeScript)")
for dir in "$ROOT"/modules/*/; do
  [ -f "$dir/pom.xml" ] || continue
  name=$(basename "$dir"); PROJECTS+=("olympus-$name:Olympus module $name")
done

step "Projects"
for entry in "${PROJECTS[@]}"; do
  key=${entry%%:*}; name=${entry#*:}
  api GET "/api/projects/search?projects=$key" >/dev/null
  if [ "$(jq -r '.paging.total // 0' "$BODY")" -gt 0 ]; then
    info "$key exists"
  else
    code=$(api POST /api/projects/create --data-urlencode "project=$key" --data-urlencode "name=$name" --data-urlencode mainBranch=main)
    [ "$code" = 200 ] || { err "create $key (HTTP $code): $(head -c 300 "$BODY")"; exit 2; }
    info "created $key"
  fi
done

step "Analysis token"
token_valid() {
  [ -s "$TOKEN_FILE" ] || return 1
  [ "$("${CURL[@]}" -m 10 -u "$(cat "$TOKEN_FILE"):" "$SONAR_HOST_URL/api/authentication/validate" | jq -r .valid 2>/dev/null)" = true ]
}
if [ "$ROTATE" = 0 ] && token_valid; then
  info "reusing valid token in ${TOKEN_FILE#"$ROOT"/}"
else
  token_name="olympus-analysis-$(date +%Y%m%d%H%M%S)"
  code=$(api POST /api/user_tokens/generate --data-urlencode "name=$token_name" --data-urlencode type=GLOBAL_ANALYSIS_TOKEN)
  [ "$code" = 200 ] || { err "token generation (HTTP $code): $(head -c 300 "$BODY")"; exit 2; }
  (umask 077; jq -r .token "$BODY" >"$TOKEN_FILE")
  info "wrote ${TOKEN_FILE#"$ROOT"/} ($token_name)"
fi

if [ "$WITH_GATE" = 1 ]; then
  step "Quality gate '$GATE_NAME'"
  if [ "$(api GET "/api/qualitygates/show?name=$(jq -rn --arg n "$GATE_NAME" '$n|@uri')")" != 200 ]; then
    code=$(api POST /api/qualitygates/create --data-urlencode "name=$GATE_NAME")
    [ "$code" = 200 ] || { err "create gate (HTTP $code): $(head -c 300 "$BODY")"; exit 2; }
    api GET "/api/qualitygates/show?name=$(jq -rn --arg n "$GATE_NAME" '$n|@uri')" >/dev/null
    info "created"
  fi
  existing=$(jq -r '[.conditions[]?.metric]|join(" ")' "$BODY")
  # metric|op|error, alternatives separated by "/" (standard-mode metric first, MQR-mode metric as fallback).
  CONDITIONS=(
    "new_coverage|LT|$SONAR_COVERAGE_MIN"
    "coverage|LT|$SONAR_COVERAGE_MIN"
    "new_bugs|GT|0/new_software_quality_reliability_issues|GT|0"
    "new_vulnerabilities|GT|0/new_software_quality_security_issues|GT|0"
    "new_security_hotspots_reviewed|LT|100"
    "security_hotspots_reviewed|LT|100"
    "new_duplicated_lines_density|GT|3"
  )
  for spec in "${CONDITIONS[@]}"; do
    added=0
    IFS='/' read -r -a alternatives <<<"$spec"
    for alt in "${alternatives[@]}"; do
      IFS='|' read -r metric op error <<<"$alt"
      if [[ " $existing " == *" $metric "* ]]; then info "condition $metric already present"; added=1; break; fi
      code=$(api POST /api/qualitygates/create_condition --data-urlencode "gateName=$GATE_NAME" \
        --data-urlencode "metric=$metric" --data-urlencode "op=$op" --data-urlencode "error=$error")
      if [ "$code" = 200 ]; then info "condition $metric $op $error"; added=1; break; fi
    done
    [ "$added" = 1 ] || warn "could not add condition '$spec' (last HTTP $code: $(head -c 200 "$BODY"))"
  done
  for entry in "${PROJECTS[@]}"; do
    key=${entry%%:*}
    code=$(api POST /api/qualitygates/select --data-urlencode "gateName=$GATE_NAME" --data-urlencode "projectKey=$key")
    case "$code" in 200|204) info "gate assigned to $key" ;; *) warn "assign gate to $key (HTTP $code)" ;; esac
  done
  if [ "$DEFAULT_GATE" = 1 ]; then
    code=$(api POST /api/qualitygates/set_as_default --data-urlencode "name=$GATE_NAME")
    info "set as default gate (HTTP $code)"
  fi
fi

step "Done"
info "UI: $SONAR_HOST_URL (admin / \$SONAR_ADMIN_PASSWORD)   next: quality/sonarqube/analyze.sh"
