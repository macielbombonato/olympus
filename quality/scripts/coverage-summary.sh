#!/usr/bin/env bash
# Prints line/branch coverage per Java module from the JaCoCo CSV reports produced by `mvn verify`.
# Usage: quality/scripts/coverage-summary.sh [--classes]   (--classes also lists the 15 least-covered classes)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

printf '%-28s %10s %10s %14s %14s\n' "module" "line %" "branch %" "lines" "branches"
for csv in platform/*/target/site/jacoco/jacoco.csv services/*/target/site/jacoco/jacoco.csv; do
  [ -f "$csv" ] || continue
  module="$(basename "$(dirname "$(dirname "$(dirname "$(dirname "$csv")")")")")"
  awk -F, -v m="$module" 'NR>1 { bm+=$6; bc+=$7; lm+=$8; lc+=$9 }
    END {
      lt=lm+lc; bt=bm+bc
      printf "%-28s %9.1f%% %9.1f%% %14s %14s\n", m,
        (lt? 100*lc/lt : 100), (bt? 100*bc/bt : 100), lc "/" lt, bc "/" bt
    }' "$csv"
done

if [ "${1:-}" = "--classes" ]; then
  echo
  echo "Least-covered classes (missed lines):"
  for csv in platform/*/target/site/jacoco/jacoco.csv services/*/target/site/jacoco/jacoco.csv; do
    [ -f "$csv" ] || continue
    awk -F, 'NR>1 && $8>0 { printf "%5d missed  %s.%s\n", $8, $2, $3 }' "$csv"
  done | sort -rn | head -40
fi
