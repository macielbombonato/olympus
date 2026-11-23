#!/usr/bin/env bash
# Lint de manifestos Kubernetes em k8s/ com kube-linter (renderizando Kustomize quando kubectl existir).
set -euo pipefail
# shellcheck source=../lib/common.sh
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_docker; require_cmd jq

OUT=$(report_dir kube-linter)
REPORT="$OUT/kube-linter.json"
RENDER="$OUT/rendered"
rm -rf "$RENDER" "$REPORT"; mkdir -p "$RENDER"

if [ ! -d "$ROOT/k8s" ]; then
  record_result kube-linter SKIP - "sem k8s/"
  exit 0
fi

if have kubectl && [ -f "$ROOT/k8s/kustomization.yaml" ]; then
  tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
  cp -R "$ROOT/k8s" "$tmp/k8s"
  stub_kustomize_inputs "$tmp/k8s"
  kubectl kustomize "$tmp/k8s" >"$RENDER/module.yaml" 2>"$RENDER/module.err" \
    && rm -f "$RENDER/module.err" \
    || { warn "kustomize render falhou: $(head -c 300 "$RENDER/module.err")"; rm -f "$RENDER/module.yaml"; }
  ls "$RENDER"/*.yaml >/dev/null 2>&1 || finish kube-linter "?" "$REPORT" 2
  MOUNT=$RENDER
  TARGETS=(/scan)
else
  MOUNT=$ROOT
  TARGETS=(/scan/k8s)
fi

step "kube-linter — $KUBE_LINTER_IMAGE"
rc=0
docker run --rm -v "$MOUNT:/scan:ro" -v "$QUALITY_ROOT/security/config/kube-linter.yaml:/kube-linter.yaml:ro" \
  "$KUBE_LINTER_IMAGE" lint --config /kube-linter.yaml --format json "${TARGETS[@]}" >"$REPORT" || rc=$?
jq -e '.' "$REPORT" >/dev/null 2>&1 || finish kube-linter "?" "$REPORT" "$rc"

jq -r '.Reports[]? | "    \(.Check)\t\(.Object.K8sObject.GroupVersionKind.Kind // "")/\(.Object.K8sObject.Name // "")\t\(.Diagnostic.Message)"' \
  "$REPORT" | head_lines 50
COUNT=0
[ "$(sev_rank "$SEVERITY")" -le 3 ] && COUNT=$(jq '[.Reports[]?] | length' "$REPORT")
finish kube-linter "$COUNT" "$REPORT"
