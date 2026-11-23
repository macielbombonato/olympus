#!/usr/bin/env bash
# HEAVY — OWASP Dependency-Check (Maven goal, no POM change) for the Java reactor and every modules/*/pom.xml.
#   NVD_API_KEY=... quality/security/scan-dependency-check.sh
# Without NVD_API_KEY the first NVD download is heavily rate-limited (can take well over an hour); get a free
# key at https://nvd.nist.gov/developers/request-an-api-key. The NVD database is cached in
# $DEPENDENCY_CHECK_DATA (default ~/.cache/olympus/dependency-check, or the olympus-m2 volume in Docker mode).
# OSS Index (needs credentials since 2025) and the npm/yarn/pnpm/.NET analyzers are disabled: npm is covered
# by scan-npm-audit.sh. Severity: CVSS >= 9 CRITICAL, >= 7 HIGH, >= 4 MEDIUM, otherwise LOW.
# Reports: quality/reports/dependency-check/<project>/dependency-check-report.{html,json,sarif}
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd jq; resolve_mvn

OUT=$(report_dir dependency-check)
CVSS=$(severity_cvss "$SEVERITY")
if have mvn; then
  DATA_DIR=${DEPENDENCY_CHECK_DATA:-$HOME/.cache/olympus/dependency-check}
else
  DATA_DIR=${DEPENDENCY_CHECK_DATA:-/root/.m2/dependency-check-data}
fi
mkdir -p "$DATA_DIR" 2>/dev/null || true
[ -n "${NVD_API_KEY:-}" ] || warn "NVD_API_KEY not set: the NVD update will be slow (see header of this script)"

PROJECTS=("olympus:$ROOT/pom.xml")
for d in "$ROOT"/modules/*/; do [ -f "$d/pom.xml" ] && PROJECTS+=("olympus-$(basename "$d"):${d%/}/pom.xml"); done

ODC_ARGS=(-DdataDirectory="$DATA_DIR" "-Dformats=HTML,JSON,SARIF" -DfailBuildOnCVSS=11
  -DsuppressionFiles="$QUALITY_ROOT/security/config/dependency-check-suppressions.xml"
  -DossIndexAnalyzerEnabled=false -DnodeAuditAnalyzerEnabled=false -DnodeAnalyzerEnabled=false
  -DyarnAuditAnalyzerEnabled=false -DpnpmAuditAnalyzerEnabled=false -DretireJsAnalyzerEnabled=false
  -DassemblyAnalyzerEnabled=false)
[ -n "${NVD_API_KEY:-}" ] && ODC_ARGS+=(-DnvdApiKey="$NVD_API_KEY")

TOTAL=0 ERROR=0
for entry in "${PROJECTS[@]}"; do
  name=${entry%%:*}; pom=${entry#*:}
  dest="$OUT/$name"; mkdir -p "$dest"
  step "Dependency-Check — $name ($DEPENDENCY_CHECK_PLUGIN, fail >= CVSS $CVSS)"
  if [ "$name" != olympus ]; then
    "${MVN[@]}" -q -f "$ROOT/pom.xml" -pl platform/olympus-module-sdk -am install -DskipTests || true
  fi
  "${MVN[@]}" -f "$pom" "$DEPENDENCY_CHECK_PLUGIN:aggregate" "${ODC_ARGS[@]}" -Dodc.outputDirectory="$dest" \
    || { err "dependency-check failed for $name"; ERROR=1; continue; }
  json="$dest/dependency-check-report.json"
  [ -f "$json" ] || { err "no JSON report for $name"; ERROR=1; continue; }
  # Score = CVSS v3/v4/v2 base score, or the textual severity mapped to its CVSS floor when no score is given.
  # shellcheck disable=SC2016 # jq program
  filter='def floor: ascii_upcase | {"CRITICAL": 9, "HIGH": 7, "MEDIUM": 4, "MODERATE": 4, "LOW": 0.1}[.] // 0;
    [.dependencies[]? | .fileName as $f | .vulnerabilities[]?
    | {f: $f, id: .name, score: (.cvssv3.baseScore // .cvssv4.baseScore // .cvssv2.score // ((.severity // "") | floor))}
    | select(.score >= $cvss)] | unique_by(.f + .id)'
  n=$(jq --argjson cvss "$CVSS" "$filter | length" "$json")
  jq -r --argjson cvss "$CVSS" "$filter | .[] | \"    \(.score)\t\(.id)\t\(.f)\"" "$json" | head_lines 40
  TOTAL=$((TOTAL + n))
done

[ "$ERROR" = 0 ] || [ "$TOTAL" -gt 0 ] || finish dependency-check "?" "$OUT" 2
finish dependency-check "$TOTAL" "$OUT"
