#!/usr/bin/env bash
# Orquestrador DAST / runtime contra o módulo rodando atrás do gateway Olympus.
#   quality/security/runtime/run.sh            # --baseline: headers, api-smoke, containers, zap, nuclei
#   quality/security/runtime/run.sh --full     # baseline + zap ativo (apenas alvos locais)
#   --only headers,api-smoke,containers,zap,zap-full,nuclei
#   --skip nuclei
#   --no-auth
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"

LEVEL=baseline AUTH_ARGS=() ONLY="" SKIP=""
while [ $# -gt 0 ]; do
  case "$1" in
    --baseline) LEVEL=baseline ;;
    --full) LEVEL=full ;;
    --no-auth) AUTH_ARGS=(--no-auth) ;;
    --gateway) export GATEWAY_URL=$2; shift ;;
    --in-network) export GATEWAY_URL_DOCKER=http://gateway:8080 ;;
    --only) ONLY=$2; shift ;;
    --skip) SKIP=$2; shift ;;
    --severity) export SEVERITY=$2; shift ;;
    -h|--help) sed -n '2,8p' "$0"; exit 0 ;;
    *) echo "opção desconhecida: $1" >&2; exit 2 ;;
  esac
  shift
done

# shellcheck source=lib.sh
. "$HERE/lib.sh"
validate_severity

if [ "$LEVEL" = full ]; then
  for u in "$GATEWAY_URL" "$GATEWAY_URL_DOCKER"; do
    case "$(host_of "$u")" in
      localhost|127.0.0.1|host.docker.internal|gateway) ;;
      *) err "--full envia ataques ativos: recusando alvo não local $u"; exit 2 ;;
    esac
  done
fi

require_stack
case "$LEVEL" in
  baseline) CHECKS=(headers api-smoke containers zap nuclei) ;;
  full) CHECKS=(headers api-smoke containers zap zap-full nuclei) ;;
esac
[ -z "$ONLY" ] || IFS=',' read -r -a CHECKS <<<"$ONLY"

QUALITY_SUMMARY_FILE=$(mktemp); export QUALITY_SUMMARY_FILE
trap 'rm -f "$QUALITY_SUMMARY_FILE"' EXIT
step "Segurança runtime do módulo '$MODULE_KEY' ($LEVEL, limite $SEVERITY): $MODULE_GATEWAY_BASE"

OVERALL=0
for check in "${CHECKS[@]}"; do
  if [[ ",$SKIP," == *",$check,"* ]]; then record_result "$check" SKIP - "--skip"; continue; fi
  rc=0
  case "$check" in
    headers) run_check headers "$HERE/headers-check.sh" || rc=$? ;;
    api-smoke) run_check api-smoke "$HERE/api-smoke.sh" || rc=$? ;;
    containers) run_check containers "$HERE/containers.sh" || rc=$? ;;
    zap) run_check zap-baseline "$HERE/zap.sh" baseline ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} || rc=$? ;;
    zap-full) run_check zap-full "$HERE/zap.sh" full ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} || rc=$? ;;
    nuclei) run_check nuclei "$HERE/nuclei.sh" ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} || rc=$? ;;
    *) err "check desconhecido '$check'"; record_result "$check" ERROR "?" "desconhecido"; rc=2 ;;
  esac
  [ "$rc" -gt "$OVERALL" ] && OVERALL=$rc
done

print_summary "$QUALITY_SUMMARY_FILE" "Segurança runtime ($MODULE_KEY)"
info "Relatórios: ${RUNTIME_REPORTS_DIR#"$ROOT"/}/"
exit "$OVERALL"
