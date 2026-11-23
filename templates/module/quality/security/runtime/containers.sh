#!/usr/bin/env bash
# Hardening dos containers do módulo via `docker inspect`:
#   - módulo não deve publicar porta no host
#   - banco do módulo não deve estar na rede olympus-net nem publicar porta no host
#   - sem privileged, capabilities extras ou docker.sock
set -euo pipefail
# shellcheck source=lib.sh
. "$(dirname "$0")/lib.sh"
validate_severity; require_docker; require_cmd jq
OUT=$(runtime_report_dir containers)
REPORT="$OUT/containers.json"
FINDINGS=$(mktemp); trap 'rm -f "$FINDINGS"' EXIT

step "Hardening de containers — $MODULE_CONTAINER, $MODULE_DB_CONTAINER"

add() {
  jq -cn --arg s "$1" --arg c "$2" --arg k "$3" --arg d "$4" '{severity: $s, container: $c, check: $k, detail: $d}' >>"$FINDINGS"
  printf '    %-8s %-24s %-22s %s\n' "$1" "$2" "$3" "$4"
}

FOUND=0
for c in "$MODULE_CONTAINER" "$MODULE_DB_CONTAINER"; do
  docker inspect "$c" >/dev/null 2>&1 || { warn "container '$c' não encontrado"; continue; }
  FOUND=$((FOUND + 1))
  user=$(docker inspect -f '{{.Config.User}}' "$c")
  privileged=$(docker inspect -f '{{.HostConfig.Privileged}}' "$c")
  capadd=$(docker inspect -f '{{join .HostConfig.CapAdd ","}}' "$c")
  mounts=$(docker inspect -f '{{range .Mounts}}{{.Source}} {{end}}' "$c")
  ports=$(docker inspect -f '{{range $p, $b := .NetworkSettings.Ports}}{{range $b}}{{.HostPort}} {{end}}{{end}}' "$c" | tr ' ' '\n' | sort -u | tr '\n' ' ')
  nets=$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' "$c")

  [ "$privileged" = true ] && add HIGH "$c" privileged "privileged: true"
  [ -n "$capadd" ] && add HIGH "$c" cap-add "$capadd"
  [[ "$mounts" == *docker.sock* ]] && add HIGH "$c" docker-socket "docker.sock montado"
  for p in $ports; do
    add HIGH "$c" host-port-published "publicou porta no host ($p); módulos devem ficar atrás do gateway"
  done
  if [ "$c" = "$MODULE_DB_CONTAINER" ] && [[ " $nets " == *" olympus-net "* ]]; then
    add HIGH "$c" db-on-shared-network "banco do módulo não pode participar da rede olympus-net"
  fi
  case "$user" in ""|root|0|0:0) [ "$c" = "$MODULE_CONTAINER" ] && add LOW "$c" root-user "executando como root" ;; esac
done

[ "$FOUND" -gt 0 ] || finish containers "?" "$REPORT" 2
jq -s '.' "$FINDINGS" >"$REPORT"
MIN=$(sev_rank "$SEVERITY")
COUNT=$(jq --argjson min "$MIN" 'def rank: if . == "CRITICAL" then 4 elif . == "HIGH" then 3 elif . == "MEDIUM" then 2 else 1 end;
  [.[] | select((.severity | rank) >= $min)] | length' "$REPORT")
finish containers "$COUNT" "$REPORT"
