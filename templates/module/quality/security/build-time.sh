#!/usr/bin/env bash
# Orquestrador de segurança em build-time do módulo.
#   quality/security/build-time.sh                 # fast: gitleaks, semgrep, npm-audit, hadolint, iac, kube-linter
#   quality/security/build-time.sh --heavy         # fast + dependency-check, osv, spotbugs, trivy-image, sbom
#   quality/security/build-time.sh --heavy-only    # apenas checks pesados
#   quality/security/build-time.sh --only semgrep,iac
#   quality/security/build-time.sh --skip hadolint
#   quality/security/build-time.sh --build-images  # com trivy-image: executa docker compose build antes
set -euo pipefail
if [ "${SKIP_SECURITY:-0}" = 1 ]; then echo "build-time security ignorado (SKIP_SECURITY=1)"; exit 0; fi
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
HERE="$QUALITY_ROOT/security"

FAST=(gitleaks semgrep npm-audit hadolint iac kube-linter)
HEAVY=(dependency-check osv spotbugs trivy-image sbom)
RUN_FAST=1 RUN_HEAVY=0 ONLY="" SKIP="" BUILD_IMAGES=0 KEEP_GOING=true
[ "${OLYMPUS_SECURITY_HEAVY:-false}" = true ] && RUN_HEAVY=1

while [ $# -gt 0 ]; do
  case "$1" in
    --fast) RUN_FAST=1 RUN_HEAVY=0 ;;
    --heavy|--full) RUN_HEAVY=1 ;;
    --heavy-only) RUN_FAST=0 RUN_HEAVY=1 ;;
    --only) ONLY=$2; shift ;;
    --only=*) ONLY=${1#*=} ;;
    --skip) SKIP=$2; shift ;;
    --skip=*) SKIP=${1#*=} ;;
    --severity) SEVERITY=$(echo "$2" | tr '[:lower:]' '[:upper:]'); shift ;;
    --severity=*) SEVERITY=$(echo "${1#*=}" | tr '[:lower:]' '[:upper:]') ;;
    --build-images) BUILD_IMAGES=1 ;;
    --keep-going=*) KEEP_GOING=${1#*=} ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) err "opção desconhecida: $1"; exit 2 ;;
  esac
  shift
done
export SEVERITY
validate_severity

SELECTED=()
if [ -n "$ONLY" ]; then
  IFS=',' read -r -a SELECTED <<<"$ONLY"
else
  [ "$RUN_FAST" = 1 ] && SELECTED+=("${FAST[@]}")
  [ "$RUN_HEAVY" = 1 ] && SELECTED+=("${HEAVY[@]}")
fi

script_for() {
  case "$1" in
    gitleaks) echo "$HERE/scan-secrets.sh" ;;
    semgrep) echo "$HERE/scan-sast.sh" ;;
    npm-audit) echo "$HERE/scan-npm-audit.sh" ;;
    hadolint) echo "$HERE/scan-dockerfiles.sh" ;;
    iac) echo "$HERE/scan-iac.sh" ;;
    kube-linter) echo "$HERE/scan-kube-linter.sh" ;;
    dependency-check) echo "$HERE/scan-dependency-check.sh" ;;
    osv) echo "$HERE/scan-osv.sh" ;;
    spotbugs) echo "$HERE/scan-spotbugs.sh" ;;
    trivy-image) echo "$HERE/scan-images.sh" ;;
    sbom) echo "$HERE/sbom.sh" ;;
    *) return 1 ;;
  esac
}

QUALITY_SUMMARY_FILE=$(mktemp)
export QUALITY_SUMMARY_FILE
trap 'rm -f "$QUALITY_SUMMARY_FILE"' EXIT
OVERALL=0
step "Segurança em build-time (limite $SEVERITY): ${SELECTED[*]+${SELECTED[*]}}"
for check in ${SELECTED[@]+"${SELECTED[@]}"}; do
  if [[ ",$SKIP," == *",$check,"* ]]; then record_result "$check" SKIP - "--skip"; continue; fi
  script=$(script_for "$check") || { err "check desconhecido '$check'"; record_result "$check" ERROR "?" "check desconhecido"; OVERALL=2; continue; }
  args=(); [ "$check" = trivy-image ] && [ "$BUILD_IMAGES" = 1 ] && args=(--build)
  rc=0
  run_check "$check" "$script" ${args[@]+"${args[@]}"} || rc=$?
  if [ "$rc" -ne 0 ]; then
    [ "$rc" -gt "$OVERALL" ] && OVERALL=$rc
    [ "$KEEP_GOING" = true ] || break
  fi
done
for check in "${HEAVY[@]}"; do
  if [ "$RUN_HEAVY" = 0 ] && [ -z "$ONLY" ]; then record_result "$check" SKIP - "heavy (--heavy para ativar)"; fi
done

print_summary "$QUALITY_SUMMARY_FILE" "Segurança build-time do módulo"
info "Relatórios: ${REPORTS_DIR#"$ROOT"/}/"
exit "$OVERALL"
