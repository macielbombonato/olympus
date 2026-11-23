#!/usr/bin/env bash
# SCA for npm projects: `npm audit --omit=dev` (production dependencies) on frontend/ and every
# modules/*/ (or $NPM_AUDIT_DIRS) that has a package-lock.json. Host npm when present, else the pinned Node image.
#   quality/security/scan-npm-audit.sh
#   NPM_AUDIT_INCLUDE_DEV=true quality/security/scan-npm-audit.sh    # also devDependencies
# Severity mapping: npm critical/high/moderate/low -> CRITICAL/HIGH/MEDIUM/LOW.
# Reports: quality/reports/npm-audit/<dir>.json
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd jq

OUT=$(report_dir npm-audit)
if [ -n "${NPM_AUDIT_DIRS:-}" ]; then
  read -r -a DIRS <<<"$NPM_AUDIT_DIRS"
else
  DIRS=(frontend)
  for d in "$ROOT"/modules/*/; do [ -f "$d/package-lock.json" ] && DIRS+=("modules/$(basename "$d")"); done
fi
OMIT=(--omit=dev); [ "${NPM_AUDIT_INCLUDE_DEV:-false}" = true ] && OMIT=()
MIN=$(sev_rank "$SEVERITY")
TOTAL=0 FAILED=0

for dir in "${DIRS[@]}"; do
  [ -f "$ROOT/$dir/package-lock.json" ] || { warn "$dir has no package-lock.json — skipped"; continue; }
  report="$OUT/$(echo "$dir" | tr '/' '_').json"
  step "npm audit ${OMIT[*]+${OMIT[*]}} — $dir"
  if have npm; then
    (cd "$ROOT/$dir" && npm audit ${OMIT[@]+"${OMIT[@]}"} --json >"$report") || true
  else
    require_docker
    docker run --rm -v "$ROOT/$dir:/app:ro" -w /app "$NODE_IMAGE" npm audit ${OMIT[@]+"${OMIT[@]}"} --json >"$report" || true
  fi
  if ! jq -e '.metadata.vulnerabilities' "$report" >/dev/null 2>&1; then
    err "npm audit produced no result for $dir: $(jq -r '.error.summary // .message // empty' "$report" 2>/dev/null | head -c 300)"
    FAILED=1; continue
  fi
  count=$(jq --argjson min "$MIN" '.metadata.vulnerabilities as $v
    | [ (if $min <= 4 then $v.critical else 0 end), (if $min <= 3 then $v.high else 0 end),
        (if $min <= 2 then $v.moderate else 0 end), (if $min <= 1 then $v.low else 0 end) ] | add' "$report")
  jq -r '.metadata.vulnerabilities | "    critical=\(.critical) high=\(.high) moderate=\(.moderate) low=\(.low)"' "$report"
  jq -r '.vulnerabilities // {} | to_entries[] | "    \(.value.severity)\t\(.key)\t\(.value.range // "")"' "$report" | head_lines 30
  TOTAL=$((TOTAL + count))
done

[ "$FAILED" = 0 ] || finish npm-audit "?" "$OUT" 2
finish npm-audit "$TOTAL" "$OUT"
