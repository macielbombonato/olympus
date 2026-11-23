#!/usr/bin/env bash
# Exibe resumo de cobertura JaCoCo (linhas e branches) após `mvn verify`.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CSV="$ROOT/target/site/jacoco/jacoco.csv"
if [ ! -f "$CSV" ]; then
  echo "jacoco.csv não encontrado (execute 'mvn verify' antes)"
  exit 0
fi

printf '%-28s %10s %10s %14s %14s\n' "módulo" "linhas %" "branch %" "linhas" "branches"
awk -F, -v m="$(basename "$ROOT")" 'NR>1 { bm+=$6; bc+=$7; lm+=$8; lc+=$9 }
  END {
    lt=lm+lc; bt=bm+bc
    printf "%-28s %9.1f%% %9.1f%% %14s %14s\n", m,
      (lt? 100*lc/lt : 100), (bt? 100*bc/bt : 100), lc "/" lt, bc "/" bt
  }' "$CSV"

if [ "${1:-}" = "--classes" ]; then
  echo
  echo "Classes com mais linhas descobertas:"
  awk -F, 'NR>1 && $8>0 { printf "%5d descobertas  %s.%s\n", $8, $2, $3 }' "$CSV" | sort -rn | head -25
fi
