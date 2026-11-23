#!/usr/bin/env bash
# Runs every SonarQube analysis of the repository (bugs, code smells, vulnerabilities, hotspots, duplication,
# coverage) against the local server started by quality/sonarqube/docker-compose.yml:
#   1. Java reactor (project key "olympus"):   mvn -B verify  ->  sonar-maven-plugin:sonar (JaCoCo XML)
#   2. Standalone modules (modules/*/pom.xml, key "olympus-<dir>") and any --module <path> (external repo)
#   3. Frontend (project key "olympus-frontend"): vitest coverage -> sonar-scanner-cli container (lcov), or the
#      npm scanner (@sonar/scan, JRE provisioned by the server) when Docker is not usable
# Usage: quality/sonarqube/analyze.sh [--java-only|--frontend-only] [--skip-build] [--strict-coverage]
#                                     [--wait] [--module PATH]...
#   --skip-build       reuse existing target/ and frontend/coverage/ reports (no mvn verify / vitest)
#   --strict-coverage  keep the JaCoCo `check` gate of `mvn verify` (default: report coverage, let Sonar judge)
#   --wait             wait for the quality gate and exit non-zero when it fails (sonar.qualitygate.wait)
# Token: $SONAR_TOKEN or quality/sonarqube/.token (written by bootstrap.sh).
# Env: MAVEN_CMD="<maven command>" (e.g. a wrapper with proxy settings) overrides host mvn / Maven image;
#      SONAR_SCANNER_MODE=auto|docker|native picks the frontend scanner (auto: Docker when reachable, else npm).
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
SONAR_DIR="$QUALITY_ROOT/sonarqube"
load_env_file "$SONAR_DIR/.env"
. "$SONAR_DIR/scope.sh"

SONAR_HOST_URL=${SONAR_HOST_URL:-http://localhost:${SONAR_HOST_PORT:-9000}}
SONAR_HOST_URL_DOCKER=${SONAR_HOST_URL_DOCKER:-http://host.docker.internal:${SONAR_HOST_PORT:-9000}}
SONAR_DOCKER_NETWORK=${SONAR_DOCKER_NETWORK:-}
SONAR_SCANNER_MODE=${SONAR_SCANNER_MODE:-auto}
SONAR_SCANNER_NPM=${SONAR_SCANNER_NPM:-@sonar/scan@5.1.0}
RUN_JAVA=1 RUN_FRONTEND=1 BUILD=1 STRICT=0 WAIT=false
EXTRA_MODULES=()

while [ $# -gt 0 ]; do
  case "$1" in
    --java-only) RUN_FRONTEND=0 ;;
    --frontend-only) RUN_JAVA=0 ;;
    --skip-build) BUILD=0 ;;
    --strict-coverage) STRICT=1 ;;
    --wait) WAIT=true ;;
    --module) EXTRA_MODULES+=("$2"); shift ;;
    -h|--help) sed -n '2,15p' "$0"; exit 0 ;;
    *) err "unknown option $1"; exit 2 ;;
  esac
  shift
done

if [ -z "${SONAR_TOKEN:-}" ]; then
  [ -s "$SONAR_DIR/.token" ] || { err "no SONAR_TOKEN and no quality/sonarqube/.token — run quality/sonarqube/bootstrap.sh"; exit 2; }
  SONAR_TOKEN=$(cat "$SONAR_DIR/.token")
fi
export SONAR_TOKEN

QUALITY_SUMMARY_FILE=${QUALITY_SUMMARY_FILE:-$(mktemp)}
export QUALITY_SUMMARY_FILE
OVERALL=0

# $MAVEN_CMD, else host Maven when available, otherwise the pinned Maven image (repo mounted at the same absolute
# path so the JaCoCo report paths are identical, ~/.m2 cached in a named volume).
if [ -n "${MAVEN_CMD:-}" ]; then
  read -r -a MVN <<<"$MAVEN_CMD"; MVN+=(-B); MVN_SONAR_URL=$SONAR_HOST_URL
elif have mvn; then
  MVN=(mvn -B); MVN_SONAR_URL=$SONAR_HOST_URL
else
  require_docker
  MVN=(docker run --rm --add-host host.docker.internal:host-gateway -v "$ROOT:$ROOT" -w "$ROOT"
       -v olympus-m2:/root/.m2 -e SONAR_TOKEN ${SONAR_DOCKER_NETWORK:+--network "$SONAR_DOCKER_NETWORK"}
       "$MAVEN_IMAGE" mvn -B)
  MVN_SONAR_URL=$SONAR_HOST_URL_DOCKER
fi
VERIFY_FLAGS=(); [ "$STRICT" = 1 ] || VERIFY_FLAGS=(-Djacoco.haltOnFailure=false)

# shellcheck disable=SC2329 # invoked indirectly: run_analysis "$@"
sonar_maven() { # sonar_maven <project-key> <project-name> [mvn args...]
  local key=$1 name=$2; shift 2
  "${MVN[@]}" "$@" "$SONAR_MAVEN_PLUGIN:sonar" \
    -Dsonar.host.url="$MVN_SONAR_URL" \
    -Dsonar.projectKey="$key" -Dsonar.projectName="$name" \
    -Dsonar.coverage.jacoco.xmlReportPaths="target/site/jacoco/jacoco.xml,$ROOT/coverage/target/site/jacoco-aggregate/jacoco.xml,$ROOT/target/site/jacoco-aggregate/jacoco.xml" \
    -Dsonar.exclusions="$SONAR_JAVA_EXCLUSIONS" \
    -Dsonar.coverage.exclusions="$SONAR_JAVA_COVERAGE_EXCLUSIONS" \
    -Dsonar.qualitygate.wait="$WAIT"
}
run_analysis() { # run_analysis <label> <cmd...>
  local label=$1; shift
  if "$@"; then record_result "$label" PASS - "$SONAR_HOST_URL"; else record_result "$label" FAIL - "$SONAR_HOST_URL"; OVERALL=1; fi
}

if [ "$RUN_JAVA" = 1 ]; then
  step "Java reactor -> project 'olympus'"
  if [ "$BUILD" = 1 ]; then
    "${MVN[@]}" -f "$ROOT/pom.xml" verify ${VERIFY_FLAGS[@]+"${VERIFY_FLAGS[@]}"} || { warn "mvn verify failed — analysis continues with the reports that exist"; OVERALL=1; }
  fi
  run_analysis sonar:olympus sonar_maven olympus "Olympus platform (Java)" -f "$ROOT/pom.xml"

  MODULE_DIRS=()
  for dir in "$ROOT"/modules/*/; do [ -f "$dir/pom.xml" ] && MODULE_DIRS+=("${dir%/}"); done
  for dir in ${EXTRA_MODULES[@]+"${EXTRA_MODULES[@]}"}; do MODULE_DIRS+=("$(cd "$dir" && pwd)"); done
  if [ "${#MODULE_DIRS[@]}" -gt 0 ]; then
    step "Installing olympus-module-sdk for standalone modules"
    "${MVN[@]}" -q -f "$ROOT/pom.xml" -pl platform/olympus-module-sdk -am install -DskipTests
    for dir in "${MODULE_DIRS[@]}"; do
      key="olympus-$(basename "$dir")"
      step "Module $dir -> project '$key'"
      if [ "$BUILD" = 1 ]; then
        "${MVN[@]}" -f "$dir/pom.xml" verify ${VERIFY_FLAGS[@]+"${VERIFY_FLAGS[@]}"} || { warn "mvn verify failed for $dir"; OVERALL=1; }
      fi
      run_analysis "sonar:$key" sonar_maven "$key" "Olympus module $(basename "$dir")" -f "$dir/pom.xml"
    done
  else
    info "no standalone module under modules/ (pass --module PATH for an external module repository)"
  fi
fi

if [ "$RUN_FRONTEND" = 1 ]; then
  step "Frontend -> project 'olympus-frontend'"
  if [ "$BUILD" = 1 ]; then
    if have npm; then
      [ -d "$ROOT/frontend/node_modules" ] || (cd "$ROOT/frontend" && npm ci --no-audit --no-fund)
      (cd "$ROOT/frontend" && npx --no-install vitest run --coverage) || { warn "frontend tests/coverage failed — analysis continues"; OVERALL=1; }
    else
      warn "npm not found: skipping frontend tests; using existing frontend/coverage/lcov.info if present"
    fi
  fi
  [ -f "$ROOT/frontend/coverage/lcov.info" ] || warn "frontend/coverage/lcov.info not found — Sonar will report 0% frontend coverage"
  FRONTEND_VERSION=$(jq -r '.version // empty' "$ROOT/frontend/package.json" 2>/dev/null || true)
  mode=$SONAR_SCANNER_MODE
  if [ "$mode" = auto ]; then
    if have docker && docker info >/dev/null 2>&1; then mode=docker; else mode=native; fi
  fi
  case "$mode" in
    docker)
      require_docker
      run_analysis sonar:olympus-frontend docker run --rm --add-host host.docker.internal:host-gateway \
        ${SONAR_DOCKER_NETWORK:+--network "$SONAR_DOCKER_NETWORK"} \
        -e SONAR_HOST_URL="$SONAR_HOST_URL_DOCKER" -e SONAR_TOKEN \
        -v "$ROOT/frontend:/usr/src" -w /usr/src \
        "$SONAR_SCANNER_IMAGE" \
        -Dproject.settings=/usr/src/sonar-project.properties \
        -Dsonar.working.directory=/tmp/.scannerwork \
        ${FRONTEND_VERSION:+-Dsonar.projectVersion="$FRONTEND_VERSION"} \
        -Dsonar.qualitygate.wait="$WAIT"
      ;;
    native)
      require_cmd npx
      info "Docker not used: npm scanner $SONAR_SCANNER_NPM"
      # shellcheck disable=SC2329 # invoked indirectly: run_analysis "$@"
      npm_scan() { (cd "$ROOT/frontend" && SONAR_HOST_URL="$SONAR_HOST_URL" npx --yes "$SONAR_SCANNER_NPM" "$@"); }
      run_analysis sonar:olympus-frontend npm_scan \
        -Dproject.settings=sonar-project.properties \
        ${FRONTEND_VERSION:+-Dsonar.projectVersion="$FRONTEND_VERSION"} \
        -Dsonar.qualitygate.wait="$WAIT"
      ;;
    *) err "SONAR_SCANNER_MODE must be auto|docker|native (got '$mode')"; exit 2 ;;
  esac
fi

print_summary "$QUALITY_SUMMARY_FILE" "SonarQube analyses"
info "Dashboards: $SONAR_HOST_URL/projects"
exit "$OVERALL"
