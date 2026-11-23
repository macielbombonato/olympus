#!/usr/bin/env bash
# Run-time security orchestrator (DAST / vulnerability / pentest) against the RUNNING stack.
# Rules of engagement: ONLY scan a local/test Olympus stack you own. Active modes send attacks.
#
#   quality/security/runtime/run.sh                  # --baseline: headers, API smoke, containers, ZAP baseline
#                                                    #   (passive), Nuclei safe templates, Nikto
#   quality/security/runtime/run.sh --full           # baseline + ZAP ACTIVE scans (frontend + OpenAPI API scan)
#   quality/security/runtime/run.sh --pentest --i-own-this-target   # full + ffuf + sqlmap (local targets only)
#   --no-auth                     skip the JWT login (unauthenticated scans only)
#   --frontend URL --gateway URL  host-side targets (default http://localhost:3000 / http://localhost:8088)
#   --in-network                  containers use http://frontend:8080 and http://gateway:8080 on olympus-net
#   --only headers,api-smoke,containers,zap,zap-full,nuclei,nikto,pentest   explicit subset;   --skip nikto
#   --severity HIGH               exit-code threshold (CRITICAL|HIGH|MEDIUM|LOW)
#   --ajax                        add ZAP's AJAX spider (SPA routes)
# Exit: 0 clean, 1 findings >= threshold, 2 a tool could not run. Reports: quality/reports/runtime/
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"

LEVEL=baseline AUTH_ARGS=() ZAP_EXTRA=() ONLY="" SKIP="" PENTEST_ARGS=()
while [ $# -gt 0 ]; do
  case "$1" in
    --baseline) LEVEL=baseline ;;
    --full) LEVEL=full ;;
    --pentest) LEVEL=pentest ;;
    --no-auth) AUTH_ARGS=(--no-auth) ;;
    --frontend) export FRONTEND_URL=$2; shift ;;
    --gateway) export GATEWAY_URL=$2; shift ;;
    --in-network) export FRONTEND_URL_DOCKER=http://frontend:8080 GATEWAY_URL_DOCKER=http://gateway:8080 ;;
    --only) ONLY=$2; shift ;;
    --skip) SKIP=$2; shift ;;
    --severity) export SEVERITY=$2; shift ;;
    --ajax) ZAP_EXTRA+=(--ajax) ;;
    --i-own-this-target) PENTEST_ARGS+=(--i-own-this-target) ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown option $1" >&2; exit 2 ;;
  esac
  shift
done
. "$HERE/lib.sh"
validate_severity
if [ "$LEVEL" != baseline ]; then
  for u in "$FRONTEND_URL" "$GATEWAY_URL" "$FRONTEND_URL_DOCKER" "$GATEWAY_URL_DOCKER"; do
    case "$(host_of "$u")" in
      localhost|127.0.0.1|host.docker.internal|frontend|gateway) ;;
      *) err "--$LEVEL sends attacks: refusing non-local target $u (only scan your own local stack)"; exit 2 ;;
    esac
  done
fi
require_docker
require_stack

case "$LEVEL" in
  baseline) CHECKS=(headers api-smoke containers zap nuclei nikto) ;;
  full) CHECKS=(headers api-smoke containers zap zap-full nuclei nikto) ;;
  pentest) CHECKS=(headers api-smoke containers zap zap-full nuclei nikto pentest) ;;
esac
[ -z "$ONLY" ] || IFS=',' read -r -a CHECKS <<<"$ONLY"

QUALITY_SUMMARY_FILE=$(mktemp); export QUALITY_SUMMARY_FILE
trap 'rm -f "$QUALITY_SUMMARY_FILE"' EXIT
step "Run-time security ($LEVEL, threshold $SEVERITY): frontend $FRONTEND_URL, gateway $GATEWAY_URL"
info "containers target $FRONTEND_URL_DOCKER and $GATEWAY_URL_DOCKER"

OVERALL=0
for check in "${CHECKS[@]}"; do
  if [[ ",$SKIP," == *",$check,"* ]]; then record_result "$check" SKIP - "--skip"; continue; fi
  rc=0
  case "$check" in
    headers) run_check headers "$HERE/headers-check.sh" || rc=$? ;;
    api-smoke) run_check api-smoke "$HERE/api-smoke.sh" || rc=$? ;;
    containers) run_check containers "$HERE/containers.sh" || rc=$? ;;
    zap) run_check zap-baseline "$HERE/zap.sh" baseline ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} ${ZAP_EXTRA[@]+"${ZAP_EXTRA[@]}"} || rc=$? ;;
    zap-full) run_check zap-full "$HERE/zap.sh" full ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} ${ZAP_EXTRA[@]+"${ZAP_EXTRA[@]}"} || rc=$? ;;
    nuclei) run_check nuclei "$HERE/nuclei.sh" ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} || rc=$? ;;
    nikto) run_check nikto "$HERE/nikto.sh" || rc=$? ;;
    pentest) run_check pentest "$HERE/pentest.sh" ${PENTEST_ARGS[@]+"${PENTEST_ARGS[@]}"} || rc=$? ;;
    *) err "unknown check '$check'"; record_result "$check" ERROR "?" "unknown check"; rc=2 ;;
  esac
  if [ "$rc" -gt "$OVERALL" ]; then OVERALL=$rc; fi
done

print_summary "$QUALITY_SUMMARY_FILE" "Run-time security"
info "Reports: ${RUNTIME_REPORTS_DIR#"$ROOT"/}/  (open the *.html files in a browser)"
exit "$OVERALL"
