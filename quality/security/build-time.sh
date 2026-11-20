#!/usr/bin/env bash
# Build-time security orchestrator. Runs the FAST checks by default; HEAVY ones are opt-in.
#
#   quality/security/build-time.sh                    # fast: secrets, SAST, npm audit, Dockerfiles, IaC, kube-linter
#   quality/security/build-time.sh --heavy            # fast + Dependency-Check, SpotBugs/FindSecBugs, Trivy images, SBOM
#   quality/security/build-time.sh --heavy-only       # only the heavy checks
#   quality/security/build-time.sh --only semgrep,iac # explicit subset (names below)
#   quality/security/build-time.sh --skip npm-audit   # drop some checks
#   quality/security/build-time.sh --severity MEDIUM  # threshold (default HIGH; env SEVERITY)
#   quality/security/build-time.sh --build-images     # with trivy-image: docker compose build first
#   quality/security/build-time.sh --keep-going=false # stop at the first failing check
#
# Fast:  gitleaks semgrep npm-audit hadolint iac kube-linter
# Heavy: dependency-check spotbugs trivy-image sbom
# Env:   OLYMPUS_SECURITY_HEAVY=true enables heavy by default; NVD_API_KEY for Dependency-Check.
# Exit:  0 all clean, 1 findings >= threshold in any check, 2 a tool could not run.
# Reports: quality/reports/<tool>/ ; summary table at the end. Docs: docs/quality-security.md
set -euo pipefail
if [ "${SKIP_SECURITY:-0}" = 1 ]; then echo "build-time security checks skipped (SKIP_SECURITY=1)"; exit 0; fi
. "$(dirname "$0")/../lib/common.sh"
HERE="$QUALITY_ROOT/security"

FAST=(gitleaks semgrep npm-audit hadolint iac kube-linter)
HEAVY=(dependency-check spotbugs trivy-image sbom)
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
    -h|--help) sed -n '2,19p' "$0"; exit 0 ;;
    *) err "unknown option $1"; exit 2 ;;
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
step "Build-time security checks (threshold $SEVERITY): ${SELECTED[*]+${SELECTED[*]}}"
for check in ${SELECTED[@]+"${SELECTED[@]}"}; do
  if [[ ",$SKIP," == *",$check,"* ]]; then record_result "$check" SKIP - "--skip"; continue; fi
  script=$(script_for "$check") || { err "unknown check '$check'"; record_result "$check" ERROR "?" "unknown check"; OVERALL=2; continue; }
  args=(); [ "$check" = trivy-image ] && [ "$BUILD_IMAGES" = 1 ] && args=(--build)
  rc=0
  run_check "$check" "$script" ${args[@]+"${args[@]}"} || rc=$?
  if [ "$rc" -ne 0 ]; then
    [ "$rc" -gt "$OVERALL" ] && OVERALL=$rc
    [ "$KEEP_GOING" = true ] || break
  fi
done
for check in "${HEAVY[@]}"; do
  if [ "$RUN_HEAVY" = 0 ] && [ -z "$ONLY" ]; then record_result "$check" SKIP - "heavy (enable with --heavy)"; fi
done

print_summary "$QUALITY_SUMMARY_FILE" "Build-time security"
info "Reports: ${REPORTS_DIR#"$ROOT"/}/"
exit "$OVERALL"
