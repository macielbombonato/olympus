#!/usr/bin/env bash
# Dockerfile lint with Hadolint (Docker): every Dockerfile in the repo (docker/service.Dockerfile,
# frontend/Dockerfile, templates/module/Dockerfile).
# Severity mapping: hadolint error -> HIGH, warning -> MEDIUM, info -> LOW (style is never counted).
# Report: quality/reports/hadolint/hadolint.json
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_docker; require_cmd jq

OUT=$(report_dir hadolint)
REPORT="$OUT/hadolint.json"
FILES=()
while IFS= read -r f; do FILES+=("${f#"$ROOT"/}"); done < <(
  find "$ROOT" \( -name node_modules -o -name target -o -name .tmp -o -name .git -o -path "$REPORTS_DIR" \) -prune -o \
    -type f \( -name Dockerfile -o -name '*.Dockerfile' -o -name 'Dockerfile.*' \) -print | sort)
[ "${#FILES[@]}" -gt 0 ] || { warn "no Dockerfile found"; finish hadolint 0 "$REPORT"; }
step "Hadolint — $HADOLINT_IMAGE (${FILES[*]})"

rc=0
docker run --rm -v "$ROOT:/src:ro" -w /src "$HADOLINT_IMAGE" \
  hadolint --config /src/quality/security/config/hadolint.yaml --format json --no-fail "${FILES[@]}" >"$REPORT" || rc=$?
jq -e 'type == "array"' "$REPORT" >/dev/null 2>&1 || finish hadolint "?" "$REPORT" "$rc"

MIN=$(sev_rank "$SEVERITY")
# shellcheck disable=SC2016 # jq program: $min is a jq variable
FILTER='def rank: if . == "error" then 3 elif . == "warning" then 2 elif . == "info" then 1 else 0 end;
  [.[] | select((.level | rank) >= $min)]'
jq -r '.[] | "    \(.level)\t\(.code)\t\(.file):\(.line)\t\(.message)"' "$REPORT" | head_lines 50
finish hadolint "$(jq --argjson min "$MIN" "$FILTER | length" "$REPORT")" "$REPORT" "$rc"
