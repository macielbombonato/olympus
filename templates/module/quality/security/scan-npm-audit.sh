#!/usr/bin/env bash
# SCA npm (`npm audit --omit=dev`) caso o módulo possua frontend Node (package-lock.json).
# Se o módulo usar apenas UI estática sem Node/npm, registra SKIP e retorna 0.
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd jq

DIRS=()
[ -f "$ROOT/frontend/package-lock.json" ] && DIRS+=("frontend")
[ -f "$ROOT/package-lock.json" ] && DIRS+=(".")

if [ "${#DIRS[@]}" -eq 0 ]; then
  info "sem package-lock.json no módulo — npm-audit ignorado"
  record_result npm-audit SKIP - "sem frontend Node/package-lock.json"
  exit 0
fi

OUT=$(report_dir npm-audit)
OMIT=(--omit=dev); [ "${NPM_AUDIT_INCLUDE_DEV:-false}" = true ] && OMIT=()
MIN=$(sev_rank "$SEVERITY")
TOTAL=0 FAILED=0

for dir in "${DIRS[@]}"; do
  report="$OUT/$(echo "$dir" | tr './' '__').json"
  step "npm audit ${OMIT[*]+${OMIT[*]}} — $dir"
  if have npm; then
    (cd "$ROOT/$dir" && npm audit ${OMIT[@]+"${OMIT[@]}"} --json >"$report") || true
  else
    require_docker
    docker run --rm -v "$ROOT/$dir:/app:ro" -w /app "$NODE_IMAGE" npm audit ${OMIT[@]+"${OMIT[@]}"} --json >"$report" || true
  fi
  if ! jq -e '.metadata.vulnerabilities' "$report" >/dev/null 2>&1; then
    err "npm audit sem resultado válido para $dir"; FAILED=1; continue
  fi
  count=$(jq --argjson min "$MIN" '.metadata.vulnerabilities as $v
    | [ (if $min <= 4 then $v.critical else 0 end), (if $min <= 3 then $v.high else 0 end),
        (if $min <= 2 then $v.moderate else 0 end), (if $min <= 1 then $v.low else 0 end) ] | add' "$report")
  TOTAL=$((TOTAL + count))
done

[ "$FAILED" = 0 ] || finish npm-audit "?" "$OUT" 2
finish npm-audit "$TOTAL" "$OUT"
