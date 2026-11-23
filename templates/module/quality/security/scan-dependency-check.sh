#!/usr/bin/env bash
# HEAVY — OWASP Dependency-Check no pom.xml do módulo (CVSS >= $SEVERITY falha).
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd jq; resolve_mvn

OUT=$(report_dir dependency-check)
CVSS=$(severity_cvss "$SEVERITY")
DATA_DIR=${DEPENDENCY_CHECK_DATA:-$HOME/.cache/olympus/dependency-check}
have mvn || DATA_DIR=${DEPENDENCY_CHECK_DATA:-/root/.m2/dependency-check-data}
mkdir -p "$DATA_DIR" 2>/dev/null || true
[ -n "${NVD_API_KEY:-}" ] || warn "NVD_API_KEY não definida: primeira carga do NVD pode ser lenta"

ODC_ARGS=(-DdataDirectory="$DATA_DIR" '-Dformats=HTML,JSON,SARIF' -DfailBuildOnCVSS=11
  -DsuppressionFiles="$QUALITY_ROOT/security/config/dependency-check-suppressions.xml"
  -DossIndexAnalyzerEnabled=false -DnodeAuditAnalyzerEnabled=false -DnodeAnalyzerEnabled=false
  -DyarnAuditAnalyzerEnabled=false -DpnpmAuditAnalyzerEnabled=false -DretireJsAnalyzerEnabled=false
  -DassemblyAnalyzerEnabled=false -Dodc.outputDirectory="$OUT")
[ -n "${NVD_API_KEY:-}" ] && ODC_ARGS+=(-DnvdApiKey="$NVD_API_KEY")

step "Dependency-Check — $DEPENDENCY_CHECK_PLUGIN (falha >= CVSS $CVSS)"
"${MVN[@]}" -f "$ROOT/pom.xml" "$DEPENDENCY_CHECK_PLUGIN:aggregate" "${ODC_ARGS[@]}" \
  || finish dependency-check "?" "$OUT" 2

JSON="$OUT/dependency-check-report.json"
[ -f "$JSON" ] || finish dependency-check "?" "$OUT" 2
# shellcheck disable=SC2016 # jq program
filter='def floor: ascii_upcase | {"CRITICAL": 9, "HIGH": 7, "MEDIUM": 4, "MODERATE": 4, "LOW": 0.1}[.] // 0;
  [.dependencies[]? | .fileName as $f | .vulnerabilities[]?
  | {f: $f, id: .name, score: (.cvssv3.baseScore // .cvssv4.baseScore // .cvssv2.score // ((.severity // "") | floor))}
  | select(.score >= $cvss)] | unique_by(.f + .id)'
TOTAL=$(jq --argjson cvss "$CVSS" "$filter | length" "$JSON")
jq -r --argjson cvss "$CVSS" "$filter | .[] | \"    \(.score)\t\(.id)\t\(.f)\"" "$JSON" | head_lines 40
finish dependency-check "$TOTAL" "$OUT"
