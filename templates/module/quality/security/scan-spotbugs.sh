#!/usr/bin/env bash
# HEAVY — SpotBugs + FindSecBugs no módulo Java.
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd python3; resolve_mvn

OUT=$(report_dir spotbugs)
PLUGIN_DIR="$OUT/plugins"; mkdir -p "$PLUGIN_DIR"
case "$SEVERITY" in CRITICAL) MAX_RANK=4 ;; HIGH) MAX_RANK=9 ;; MEDIUM) MAX_RANK=14 ;; *) MAX_RANK=20 ;; esac

step "Baixando $FINDSECBUGS_ARTIFACT"
"${MVN[@]}" -q -f "$ROOT/pom.xml" -N dependency:copy -Dartifact="$FINDSECBUGS_ARTIFACT" -DoutputDirectory="$PLUGIN_DIR"
JARS=("$PLUGIN_DIR"/findsecbugs-plugin-*.jar)
FSB_JAR=${JARS[0]}
[ -f "$FSB_JAR" ] || { err "FindSecBugs jar não encontrado"; finish spotbugs "?" "$OUT" 2; }

SB_ARGS=(-DskipTests -Djacoco.skip=true
  -Dspotbugs.pluginList="$FSB_JAR"
  -Dspotbugs.includeFilterFile="$QUALITY_ROOT/security/config/spotbugs-include.xml"
  -Dspotbugs.excludeFilterFile="$QUALITY_ROOT/security/config/spotbugs-exclude.xml"
  -Dspotbugs.effort=Max -Dspotbugs.threshold=Low
  -Dspotbugs.xmlOutput=true -Dspotbugs.sarifOutput=true -Dspotbugs.failOnError=false)

step "SpotBugs/FindSecBugs — pom.xml"
"${MVN[@]}" -f "$ROOT/pom.xml" compile "$SPOTBUGS_PLUGIN:check" "${SB_ARGS[@]}" \
  || finish spotbugs "?" "$OUT" 2

FINDINGS="$OUT/findings.tsv"; : >"$FINDINGS"
XML="$ROOT/target/spotbugsXml.xml"
if [ -f "$XML" ]; then
  cp "$XML" "$OUT/spotbugsXml.xml"
  [ -f "$ROOT/target/spotbugsSarif.json" ] && cp "$ROOT/target/spotbugsSarif.json" "$OUT/spotbugs.sarif"
  python3 - "$XML" >>"$FINDINGS" <<'PY'
import sys, xml.etree.ElementTree as ET
for bug in ET.parse(sys.argv[1]).getroot().iter("BugInstance"):
    cls = bug.find("Class")
    print(f'{bug.get("rank", "20")}\t{bug.get("type")}\t{cls.get("classname") if cls is not None else ""}')
PY
fi
TOTAL=$(awk -F'\t' -v max="$MAX_RANK" '$1 <= max' "$FINDINGS" | wc -l | tr -d ' ')
finish spotbugs "$TOTAL" "$OUT"
