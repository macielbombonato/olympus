#!/usr/bin/env bash
# HEAVY — Trivy image scan (vulnerabilities + embedded secrets) of every local olympus/* image.
#   quality/security/scan-images.sh            # images already built (docker compose build)
#   quality/security/scan-images.sh --build    # build the platform images first
#   TRIVY_IGNORE_UNFIXED=true ...              # only CVEs that have a fixed version
#   IMAGE_FILTER='olympus/*' (default)          # docker image reference filter
# Reports: quality/reports/trivy-image/<image>.json
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_docker; require_cmd jq

[ "${1:-}" = --build ] && { step "docker compose build"; (cd "$ROOT" && docker compose build); }

OUT=$(report_dir trivy-image)
SEVS=$(severities_at_or_above "$SEVERITY")
IMAGES=()
while IFS= read -r img; do IMAGES+=("$img"); done < <(
  docker image ls --format '{{.Repository}}:{{.Tag}}' --filter "reference=${IMAGE_FILTER:-olympus/*}" | grep -v '<none>' | sort -u)
[ "${#IMAGES[@]}" -gt 0 ] || { err "no ${IMAGE_FILTER:-olympus/*} image found — run 'docker compose build' or pass --build"; finish trivy-image "?" "$OUT" 2; }

EXTRA=(); [ "${TRIVY_IGNORE_UNFIXED:-false}" = true ] && EXTRA+=(--ignore-unfixed)
TOTAL=0 ERROR=0
for image in "${IMAGES[@]}"; do
  name=$(echo "$image" | tr '/:' '__')
  step "Trivy image — $image ($TRIVY_IMAGE, severities $SEVS)"
  rc=0
  docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v olympus-trivy-cache:/root/.cache/trivy \
    -v "$OUT:/out" -v "$QUALITY_ROOT/security/config/trivyignore:/trivyignore:ro" \
    "$TRIVY_IMAGE" image --quiet --exit-code 0 --scanners vuln,secret --severity "$SEVS" \
    --ignorefile /trivyignore "${EXTRA[@]+"${EXTRA[@]}"}" --format json --output "/out/$name.json" "$image" || rc=$?
  if ! jq -e . "$OUT/$name.json" >/dev/null 2>&1; then err "trivy failed on $image (exit $rc)"; ERROR=1; continue; fi
  n=$(jq '[.Results[]? | ((.Vulnerabilities // []) + (.Secrets // []))[]] | length' "$OUT/$name.json")
  jq -r '.Results[]? | .Target as $t | (.Vulnerabilities // [])[]
         | "    \(.Severity)\t\(.VulnerabilityID)\t\(.PkgName) \(.InstalledVersion) -> \(.FixedVersion // "no fix")\t\($t)"' \
    "$OUT/$name.json" | head_lines 30
  info "$image: $n finding(s)"
  TOTAL=$((TOTAL + n))
done

[ "$ERROR" = 0 ] || [ "$TOTAL" -gt 0 ] || finish trivy-image "?" "$OUT" 2
finish trivy-image "$TOTAL" "$OUT"
