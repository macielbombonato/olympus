#!/usr/bin/env bash
# HEAVY — SpotBugs + FindSecBugs (security detectors only) for the Java reactor and modules/*/pom.xml,
# without any POM change: the FindSecBugs jar is fetched with dependency:copy and handed to SpotBugs through
# -Dspotbugs.pluginList; the include filter keeps only the SECURITY / MALICIOUS_CODE categories.
# Severity from the SpotBugs bug rank: 1-4 CRITICAL ("scariest"), 5-9 HIGH, 10-14 MEDIUM, 15-20 LOW.
# Reports: quality/reports/spotbugs/<module>-spotbugsXml.xml (+ .sarif) and findings.tsv
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd python3; resolve_mvn

OUT=$(report_dir spotbugs)
PLUGIN_DIR="$OUT/plugins"; mkdir -p "$PLUGIN_DIR"
case "$SEVERITY" in CRITICAL) MAX_RANK=4 ;; HIGH) MAX_RANK=9 ;; MEDIUM) MAX_RANK=14 ;; *) MAX_RANK=20 ;; esac

step "Fetching $FINDSECBUGS_ARTIFACT"
"${MVN[@]}" -q -f "$ROOT/pom.xml" -N dependency:copy -Dartifact="$FINDSECBUGS_ARTIFACT" -DoutputDirectory="$PLUGIN_DIR"
JARS=("$PLUGIN_DIR"/findsecbugs-plugin-*.jar)
FSB_JAR=${JARS[0]}
[ -f "$FSB_JAR" ] || { err "FindSecBugs jar not downloaded"; finish spotbugs "?" "$OUT" 2; }

SB_ARGS=(-DskipTests -Djacoco.skip=true
  -Dspotbugs.pluginList="$FSB_JAR"
  -Dspotbugs.includeFilterFile="$QUALITY_ROOT/security/config/spotbugs-security-include.xml"
  -Dspotbugs.excludeFilterFile="$QUALITY_ROOT/security/config/spotbugs-security-exclude.xml"
  -Dspotbugs.effort=Max -Dspotbugs.threshold=Low
  -Dspotbugs.xmlOutput=true -Dspotbugs.sarifOutput=true -Dspotbugs.failOnError=false)

POMS=("$ROOT/pom.xml")
for d in "$ROOT"/modules/*/; do [ -f "$d/pom.xml" ] && POMS+=("${d%/}/pom.xml"); done
ERROR=0
for pom in "${POMS[@]}"; do
  step "SpotBugs/FindSecBugs — ${pom#"$ROOT"/} ($SPOTBUGS_PLUGIN)"
  if [ "$pom" != "$ROOT/pom.xml" ]; then
    "${MVN[@]}" -q -f "$ROOT/pom.xml" -pl platform/olympus-module-sdk -am install -DskipTests -Djacoco.skip=true || true
  fi
  "${MVN[@]}" -f "$pom" compile "$SPOTBUGS_PLUGIN:check" "${SB_ARGS[@]}" || { err "spotbugs failed for $pom"; ERROR=1; }
done

FINDINGS="$OUT/findings.tsv"; : >"$FINDINGS"
TOTAL=0
while IFS= read -r xml; do
  module=$(basename "$(dirname "$(dirname "$xml")")")
  cp "$xml" "$OUT/$module-spotbugsXml.xml"
  [ -f "$(dirname "$xml")/spotbugsSarif.json" ] && cp "$(dirname "$xml")/spotbugsSarif.json" "$OUT/$module-spotbugs.sarif"
  python3 - "$xml" "$module" >>"$FINDINGS" <<'PY'
import sys, xml.etree.ElementTree as ET
xml, module = sys.argv[1], sys.argv[2]
for bug in ET.parse(xml).getroot().iter("BugInstance"):
    cls = bug.find("Class")
    print(f'{bug.get("rank", "20")}\t{bug.get("type")}\t{module}\t{cls.get("classname") if cls is not None else ""}')
PY
done < <(find "$ROOT" \( -name node_modules -o -name .tmp -o -path "$REPORTS_DIR" \) -prune -o \
           -path '*/target/spotbugsXml.xml' -print)
TOTAL=$(awk -F'\t' -v max="$MAX_RANK" '$1 <= max' "$FINDINGS" | wc -l | tr -d ' ')
sort -n "$FINDINGS" | awk -F'\t' '{printf "    rank %s\t%s\t%s\t%s\n", $1, $2, $3, $4}' | head_lines 50

[ "$ERROR" = 0 ] || [ "$TOTAL" -gt 0 ] || finish spotbugs "?" "$OUT" 2
finish spotbugs "$TOTAL" "$OUT"
