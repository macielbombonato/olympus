#!/usr/bin/env bash
# SAST com Semgrep (Java, Dockerfile, Kubernetes + regras específicas de módulo Olympus).
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_docker; require_cmd jq

RULESETS=${SEMGREP_RULESETS:-"p/owasp-top-ten p/java p/dockerfile p/kubernetes"}
OUT=$(report_dir semgrep)
REPORT="$OUT/semgrep.json"
rm -f "$REPORT" "$OUT/semgrep.sarif"
step "Semgrep — $SEMGREP_IMAGE ($RULESETS)"

ARGS=(semgrep scan --metrics=off --quiet --timeout 60
      --json-output=/out/semgrep.json --sarif-output=/out/semgrep.sarif
      --exclude=node_modules --exclude=target --exclude=dist --exclude=coverage
      --exclude=.tmp --exclude=quality/reports --exclude='*.min.js')
for r in $RULESETS; do ARGS+=(--config "$r"); done
ARGS+=(--config /src/quality/security/config/semgrep-module.yml)

rc=0
docker run --rm -v "$ROOT:/src:ro" -v "$OUT:/out" -w /src -e SEMGREP_SEND_METRICS=off \
  -e GIT_CONFIG_COUNT=1 -e GIT_CONFIG_KEY_0=safe.directory -e GIT_CONFIG_VALUE_0='*' \
  "$SEMGREP_IMAGE" "${ARGS[@]}" || rc=$?

[ -s "$REPORT" ] || finish semgrep "?" "$REPORT" "$rc"
MIN=$(sev_rank "$SEVERITY")
# shellcheck disable=SC2016 # jq program: $s/$min are jq variables, not shell expansions
FILTER='def rank: (ascii_upcase) as $s
  | if $s == "CRITICAL" then 4 elif ($s == "ERROR" or $s == "HIGH") then 3
    elif ($s == "WARNING" or $s == "MEDIUM") then 2 elif ($s == "INFO" or $s == "LOW") then 1 else 0 end;
  [.results[] | select((.extra.severity // "INFO" | rank) >= $min)]'
COUNT=$(jq --argjson min "$MIN" "$FILTER | length" "$REPORT")
jq -r --argjson min "$MIN" "$FILTER | .[] | \"    \(.extra.severity)\t\(.check_id | split(\".\") | last)\t\(.path):\(.start.line)\"" "$REPORT" | head_lines 50
finish semgrep "$COUNT" "$REPORT" "$rc"
