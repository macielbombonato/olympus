#!/usr/bin/env bash
# Executa `mvn verify` + `sonar-maven-plugin:sonar` para o módulo (lê quality/sonarqube/.env).
#   quality/sonarqube/analyze.sh [--skip-build] [--wait]
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
SONAR_DIR="$QUALITY_ROOT/sonarqube"
load_env_file "$SONAR_DIR/.env"

SONAR_HOST_URL=${SONAR_HOST_URL:-http://localhost:${SONAR_HOST_PORT:-9010}}
SONAR_HOST_URL_DOCKER=${SONAR_HOST_URL_DOCKER:-http://host.docker.internal:${SONAR_HOST_PORT:-9010}}
SONAR_PROJECT_KEY=${SONAR_PROJECT_KEY:-olympus-example}
SONAR_PROJECT_NAME=${SONAR_PROJECT_NAME:-Olympus module example}
BUILD=1 WAIT=false

while [ $# -gt 0 ]; do
  case "$1" in
    --skip-build) BUILD=0 ;;
    --wait) WAIT=true ;;
    *) err "opção desconhecida: $1"; exit 2 ;;
  esac
  shift
done

if [ -z "${SONAR_TOKEN:-}" ]; then
  [ -s "$SONAR_DIR/.token" ] || { err "SONAR_TOKEN ausente e quality/sonarqube/.token vazio — rode bootstrap.sh"; exit 2; }
  SONAR_TOKEN=$(cat "$SONAR_DIR/.token")
fi
export SONAR_TOKEN

if have mvn; then
  MVN=(mvn -B)
  MVN_SONAR_URL="$SONAR_HOST_URL"
else
  require_docker
  MVN=(docker run --rm --add-host host.docker.internal:host-gateway -v "$ROOT:$ROOT" -w "$ROOT"
       -v olympus-m2:/root/.m2 -e SONAR_TOKEN "$MAVEN_IMAGE" mvn -B)
  MVN_SONAR_URL="$SONAR_HOST_URL_DOCKER"
fi

if [ "$BUILD" = 1 ]; then
  step "mvn verify"
  "${MVN[@]}" -f "$ROOT/pom.xml" verify
fi

step "SonarQube analysis ($SONAR_PROJECT_KEY -> $MVN_SONAR_URL)"
"${MVN[@]}" -f "$ROOT/pom.xml" "$SONAR_MAVEN_PLUGIN:sonar" \
  -Dsonar.host.url="$MVN_SONAR_URL" \
  -Dsonar.projectKey="$SONAR_PROJECT_KEY" \
  -Dsonar.projectName="$SONAR_PROJECT_NAME" \
  -Dsonar.coverage.jacoco.xmlReportPaths="$ROOT/target/site/jacoco/jacoco.xml" \
  -Dsonar.coverage.exclusions="**/*Application.java,**/*Properties.java" \
  -Dsonar.qualitygate.wait="$WAIT"
