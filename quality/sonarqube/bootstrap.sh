#!/usr/bin/env bash
# One-time (idempotent) setup of the local SonarQube through its Web API:
#   1. waits for /api/system/status = UP
#   2. replaces the factory admin/admin password with $SONAR_ADMIN_PASSWORD
#   3. creates the projects olympus and olympus-frontend (plus olympus-<dir> for a module checked out under
#      modules/<dir>; modules generated from templates/module live in their own repos — analyze.sh --module PATH)
#   4. sets the analysis scope (scope.sh / frontend/sonar-project.properties) as project settings and a
#      new-code period of $SONAR_NEW_CODE_DAYS days on projects that still inherit the global one
#   5. generates a global analysis token into quality/sonarqube/.token (gitignored, chmod 600)
#   6. creates the "Olympus" quality gate (coverage >= 90% new + overall, 0 new bugs/vulnerabilities,
#      100% hotspots reviewed) and assigns it to the projects
# Works against any reachable server (docker-compose.yml here or a native install): no Docker needed; an admin
# whose password was already changed is fine as long as it equals $SONAR_ADMIN_PASSWORD.
# Usage: quality/sonarqube/bootstrap.sh [--no-gate] [--default-gate] [--rotate-token] [--timeout SECONDS]
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
SONAR_DIR="$QUALITY_ROOT/sonarqube"
load_env_file "$SONAR_DIR/.env"
. "$SONAR_DIR/scope.sh"

SONAR_HOST_URL=${SONAR_HOST_URL:-http://localhost:${SONAR_HOST_PORT:-9000}}
SONAR_ADMIN_PASSWORD=${SONAR_ADMIN_PASSWORD:-}
SONAR_COVERAGE_MIN=${SONAR_COVERAGE_MIN:-90}
SONAR_NEW_CODE_DAYS=${SONAR_NEW_CODE_DAYS:-30}
TOKEN_FILE="$SONAR_DIR/.token"
GATE_NAME=${SONAR_GATE_NAME:-Olympus}
WITH_GATE=1 DEFAULT_GATE=0 ROTATE=0 TIMEOUT=600

while [ $# -gt 0 ]; do
  case "$1" in
    --no-gate) WITH_GATE=0 ;;
    --default-gate) DEFAULT_GATE=1 ;;
    --rotate-token) ROTATE=1 ;;
    --timeout) TIMEOUT=$2; shift ;;
    -h|--help) sed -n '2,14p' "$0"; exit 0 ;;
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

step "Project settings (analysis scope, new-code period)"
frontend_prop() { sed -n "s/^$1=//p" "$ROOT/frontend/sonar-project.properties" | tail -n 1; }
set_multi() { # set_multi <project-key> <setting> <comma-separated values>
  local key=$1 setting=$2 list=$3 v args=()
  [ -n "$list" ] || return 0
  IFS=',' read -r -a values <<<"$list"
  for v in "${values[@]}"; do args+=(--data-urlencode "values=$v"); done
  code=$(api POST /api/settings/set --data-urlencode "component=$key" --data-urlencode "key=$setting" "${args[@]}")
  case "$code" in 200|204) info "$key $setting (${#values[@]} patterns)" ;; *) warn "$key $setting (HTTP $code: $(head -c 200 "$BODY"))" ;; esac
}
for entry in "${PROJECTS[@]}"; do
  key=${entry%%:*}
  if [ "$key" = olympus-frontend ]; then
    set_multi "$key" sonar.exclusions "$(frontend_prop sonar.exclusions)"
    set_multi "$key" sonar.coverage.exclusions "$(frontend_prop sonar.coverage.exclusions)"
    set_multi "$key" sonar.cpd.exclusions "$(frontend_prop sonar.cpd.exclusions)"
  else
    set_multi "$key" sonar.exclusions "$SONAR_JAVA_EXCLUSIONS"
    set_multi "$key" sonar.coverage.exclusions "$SONAR_JAVA_COVERAGE_EXCLUSIONS"
  fi
  api GET "/api/new_code_periods/show?project=$key" >/dev/null
  if [ "$(jq -r '.inherited // true' "$BODY")" = true ]; then
    code=$(api POST /api/new_code_periods/set --data-urlencode "project=$key" \
      --data-urlencode type=NUMBER_OF_DAYS --data-urlencode "value=$SONAR_NEW_CODE_DAYS")
    case "$code" in 200|204) info "$key new code = last $SONAR_NEW_CODE_DAYS days" ;; *) warn "$key new code period (HTTP $code: $(head -c 200 "$BODY"))" ;; esac
  else
    info "$key new code period already set ($(jq -r '.type + " " + (.value // "")' "$BODY")) — kept"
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
  # A new gate already carries SonarQube's "Clean as You Code" conditions (e.g. new_coverage < 80): conditions on
  # the same metric are aligned to the values below instead of being skipped.
  GATE_JSON=$(cat "$BODY")
  existing=$(jq -r '[.conditions[]?.metric]|join(" ")' <<<"$GATE_JSON")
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
      if [[ " $existing " == *" $metric "* ]]; then
        current=$(jq -c --arg m "$metric" '.conditions[]|select(.metric==$m)' <<<"$GATE_JSON" | head -n 1)
        if [ "$(jq -r '.op + "|" + .error' <<<"$current")" = "$op|$error" ]; then
          info "condition $metric $op $error already present"
        else
          code=$(api POST /api/qualitygates/update_condition --data-urlencode "id=$(jq -r .id <<<"$current")" \
            --data-urlencode "metric=$metric" --data-urlencode "op=$op" --data-urlencode "error=$error")
          case "$code" in
            200|204) info "condition $metric updated $(jq -r '.op + " " + .error' <<<"$current") -> $op $error" ;;
            *) warn "update condition $metric (HTTP $code: $(head -c 200 "$BODY"))" ;;
          esac
        fi
        added=1; break
      fi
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
