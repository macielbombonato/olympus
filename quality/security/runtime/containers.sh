#!/usr/bin/env bash
# Container hardening of the RUNNING stack with `docker inspect`: platform containers (Compose project
# $OLYMPUS_COMPOSE_PROJECT, default olympus) plus every container on olympus-net (modules from other projects).
#   HIGH    privileged, added capabilities, docker.sock mounted, a module publishing a host port, the platform
#           publishing a host port outside $ALLOWED_PORTS (frontend, gateway, dev Postgres)
#   LOW     runs as root (image default user)
# Image CVEs are the heavy build-time check (quality/security/scan-images.sh).
# Report: quality/reports/runtime/containers/containers.json
set -euo pipefail
. "$(dirname "$0")/lib.sh"
validate_severity; require_docker; require_cmd jq
OUT=$(runtime_report_dir containers)
REPORT="$OUT/containers.json"
FINDINGS=$(mktemp); trap 'rm -f "$FINDINGS"' EXIT

PROJECT=${OLYMPUS_COMPOSE_PROJECT:-olympus}
ALLOWED_PORTS=${ALLOWED_PORTS:-"${OLYMPUS_HTTP_PORT:-3000} ${OLYMPUS_GATEWAY_PORT:-8088} ${POSTGRES_HOST_PORT:-5434}"}
step "Container hardening — project $PROJECT + network olympus-net (allowed host ports: $ALLOWED_PORTS)"

CONTAINERS=$( {
  docker ps --filter "label=com.docker.compose.project=$PROJECT" --format '{{.Names}}'
  docker ps --filter network=olympus-net --format '{{.Names}}'
} | sort -u)
[ -n "$CONTAINERS" ] || { err "no running container for project '$PROJECT' or network olympus-net"; finish containers "?" "$REPORT" 2; }

add() { # add <severity> <container> <check> <detail>
  jq -cn --arg s "$1" --arg c "$2" --arg k "$3" --arg d "$4" '{severity: $s, container: $c, check: $k, detail: $d}' >>"$FINDINGS"
  printf '    %-8s %-28s %-22s %s\n' "$1" "$2" "$3" "$4"
}

for c in $CONTAINERS; do
  user=$(docker inspect -f '{{.Config.User}}' "$c")
  privileged=$(docker inspect -f '{{.HostConfig.Privileged}}' "$c")
  capadd=$(docker inspect -f '{{join .HostConfig.CapAdd ","}}' "$c")
  mounts=$(docker inspect -f '{{range .Mounts}}{{.Source}} {{end}}' "$c")
  ports=$(docker inspect -f '{{range $p, $b := .NetworkSettings.Ports}}{{range $b}}{{.HostPort}} {{end}}{{end}}' "$c" | tr ' ' '\n' | sort -u | tr '\n' ' ')
  project=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' "$c")
  [ "$privileged" = true ] && add HIGH "$c" privileged "privileged: true"
  [ -n "$capadd" ] && add HIGH "$c" cap-add "$capadd"
  [[ "$mounts" == *docker.sock* ]] && add HIGH "$c" docker-socket "docker.sock mounted"
  for p in $ports; do
    if [ "$project" != "$PROJECT" ]; then add HIGH "$c" module-host-port "module publishes host port $p"
    elif [[ " $ALLOWED_PORTS " != *" $p "* ]]; then add HIGH "$c" unexpected-host-port "host port $p"; fi
  done
  case "$user" in ""|root|0|0:0) add LOW "$c" root-user "runs as root (image default user)" ;; esac
done

jq -s '.' "$FINDINGS" >"$REPORT"
[ -s "$FINDINGS" ] || info "no findings"
MIN=$(sev_rank "$SEVERITY")
COUNT=$(jq --argjson min "$MIN" 'def rank: if . == "CRITICAL" then 4 elif . == "HIGH" then 3 elif . == "MEDIUM" then 2 else 1 end;
  [.[] | select((.severity | rank) >= $min)] | length' "$REPORT")
finish containers "$COUNT" "$REPORT"
