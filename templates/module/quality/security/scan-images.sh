#!/usr/bin/env bash
# HEAVY — Scan Trivy da imagem Docker do módulo (CVEs + segredos embutidos).
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_docker; require_cmd jq

[ "${1:-}" = --build ] && { step "docker compose build"; (cd "$ROOT" && docker compose build); }

OUT=$(report_dir trivy-image)
SEVS=$(severities_at_or_above "$SEVERITY")
FILTER="${IMAGE_FILTER:-olympus/example-module}"
IMAGES=()
while IFS= read -r img; do IMAGES+=("$img"); done < <(
  docker image ls --format '{{.Repository}}:{{.Tag}}' --filter "reference=${FILTER}" | grep -v '<none>' | sort -u)
[ "${#IMAGES[@]}" -gt 0 ] || { err "imagem ${FILTER} não encontrada — rode 'docker compose build' ou --build"; finish trivy-image "?" "$OUT" 2; }

EXTRA=(); [ "${TRIVY_IGNORE_UNFIXED:-false}" = true ] && EXTRA+=(--ignore-unfixed)
TOTAL=0 ERROR=0
for image in "${IMAGES[@]}"; do
  name=$(echo "$image" | tr '/:' '__')
  step "Trivy image — $image"
  rc=0
  docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v olympus-trivy-cache:/root/.cache/trivy \
    -v "$OUT:/out" -v "$QUALITY_ROOT/security/config/trivyignore:/trivyignore:ro" \
    "$TRIVY_IMAGE" image --quiet --exit-code 0 --scanners vuln,secret --severity "$SEVS" \
    --ignorefile /trivyignore "${EXTRA[@]+"${EXTRA[@]}"}" --format json --output "/out/$name.json" "$image" || rc=$?
  if ! jq -e . "$OUT/$name.json" >/dev/null 2>&1; then err "trivy falhou em $image (exit $rc)"; ERROR=1; continue; fi
  n=$(jq '[.Results[]? | ((.Vulnerabilities // []) + (.Secrets // []))[]] | length' "$OUT/$name.json")
  TOTAL=$((TOTAL + n))
done

[ "$ERROR" = 0 ] || [ "$TOTAL" -gt 0 ] || finish trivy-image "?" "$OUT" 2
finish trivy-image "$TOTAL" "$OUT"
