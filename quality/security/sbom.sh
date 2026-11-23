#!/usr/bin/env bash
# HEAVY — SBOM generation (CycloneDX JSON), informational (never fails on findings):
#   - Java reactor + modules/*: CycloneDX Maven plugin makeAggregateBom (resolved dependency graph)
#   - frontend (and modules with package-lock.json): Syft over the lockfile
#   - every local olympus/* image: Syft over the image (OS packages + jars + node_modules)
# Feed the SBOMs to Dependency-Track / Trivy (`trivy sbom file.cdx.json`) for continuous monitoring.
# Reports: quality/reports/sbom/*.cdx.json
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
OUT=$(report_dir sbom)
ERROR=0

step "Java SBOM ($CYCLONEDX_MAVEN_PLUGIN)"
resolve_mvn
POMS=("olympus:$ROOT/pom.xml")
for d in "$ROOT"/modules/*/; do [ -f "$d/pom.xml" ] && POMS+=("olympus-$(basename "$d"):${d%/}/pom.xml"); done
for entry in "${POMS[@]}"; do
  name=${entry%%:*}; pom=${entry#*:}
  if "${MVN[@]}" -q -f "$pom" "$CYCLONEDX_MAVEN_PLUGIN:makeAggregateBom" -DoutputFormat=json \
       -DoutputName="$name-java.cdx" -DoutputDirectory="$OUT" -DoutputReactorProjects=false -Dcyclonedx.skipAttach=true; then
    info "$OUT/$name-java.cdx.json"
  else
    err "CycloneDX failed for $pom"; ERROR=1
  fi
done

if have docker && docker info >/dev/null 2>&1; then
  for dir in frontend "$ROOT"/modules/*/; do
    dir=${dir#"$ROOT"/}; dir=${dir%/}
    [ -f "$ROOT/$dir/package-lock.json" ] || continue
    name=$(echo "$dir" | tr '/' '_')
    step "Syft — $dir ($SYFT_IMAGE)"
    docker run --rm -v "$ROOT/$dir:/scan:ro" -v "$OUT:/out" "$SYFT_IMAGE" \
      scan dir:/scan --quiet -o "cyclonedx-json=/out/$name-npm.cdx.json" || { err "syft failed on $dir"; ERROR=1; }
  done
  while IFS= read -r image; do
    name=$(echo "$image" | tr '/:' '__')
    step "Syft — image $image"
    docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$OUT:/out" "$SYFT_IMAGE" \
      scan "docker:$image" --quiet -o "cyclonedx-json=/out/$name.cdx.json" || { err "syft failed on $image"; ERROR=1; }
  done < <(docker image ls --format '{{.Repository}}:{{.Tag}}' --filter "reference=${IMAGE_FILTER:-olympus/*}" | grep -v '<none>' | sort -u)
else
  err "Docker daemon not reachable: npm and image SBOMs skipped"; ERROR=1
fi

for f in "$OUT"/*.cdx.json; do [ -e "$f" ] && printf '    %s\n' "$f"; done || true
[ "$ERROR" = 0 ] || finish sbom "?" "$OUT" 2
finish sbom 0 "$OUT"
