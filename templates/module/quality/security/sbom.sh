#!/usr/bin/env bash
# HEAVY — Geração de SBOM CycloneDX JSON do módulo (informativo, não quebra o build).
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
OUT=$(report_dir sbom)
ERROR=0

step "Java SBOM ($CYCLONEDX_MAVEN_PLUGIN)"
resolve_mvn
if "${MVN[@]}" -q -f "$ROOT/pom.xml" "$CYCLONEDX_MAVEN_PLUGIN:makeAggregateBom" -DoutputFormat=json \
     -DoutputName="module-java.cdx" -DoutputDirectory="$OUT" -DoutputReactorProjects=false -Dcyclonedx.skipAttach=true; then
  info "$OUT/module-java.cdx.json"
else
  err "CycloneDX falhou para pom.xml"; ERROR=1
fi

if have docker && docker info >/dev/null 2>&1; then
  if [ -f "$ROOT/frontend/package-lock.json" ]; then
    step "Syft — frontend ($SYFT_IMAGE)"
    docker run --rm -v "$ROOT/frontend:/scan:ro" -v "$OUT:/out" "$SYFT_IMAGE" \
      scan dir:/scan --quiet -o "cyclonedx-json=/out/module-frontend-npm.cdx.json" || ERROR=1
  fi
  while IFS= read -r image; do
    name=$(echo "$image" | tr '/:' '__')
    step "Syft — imagem $image"
    docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$OUT:/out" "$SYFT_IMAGE" \
      scan "docker:$image" --quiet -o "cyclonedx-json=/out/$name.cdx.json" || ERROR=1
  done < <(docker image ls --format '{{.Repository}}:{{.Tag}}' --filter "reference=${IMAGE_FILTER:-olympus/example-module}" | grep -v '<none>' | sort -u)
fi

[ "$ERROR" = 0 ] || finish sbom "?" "$OUT" 2
finish sbom 0 "$OUT"
