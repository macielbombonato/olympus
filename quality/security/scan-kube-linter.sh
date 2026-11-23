#!/usr/bin/env bash
# Kubernetes manifest lint with kube-linter (Docker): k8s/overlays/* and the module template templates/module/k8s,
# rendered with `kubectl kustomize` when kubectl is installed (gitignored secrets stubbed: stub_kustomize_inputs),
# otherwise the raw k8s/base and templates/module/k8s. Config: quality/security/config/kube-linter.yaml.
# kube-linter has no severity: every failed check counts as HIGH (fix it or exclude the check with a reason).
# Report: quality/reports/kube-linter/kube-linter.json
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_docker; require_cmd jq

OUT=$(report_dir kube-linter)
REPORT="$OUT/kube-linter.json"
RENDER="$OUT/rendered"
rm -rf "$RENDER" "$REPORT"; mkdir -p "$RENDER"

if have kubectl; then
  tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
  cp -R "$ROOT/k8s" "$tmp/k8s"
  mkdir -p "$tmp/templates" && cp -R "$ROOT/templates/module" "$tmp/templates/module"
  targets=()
  for overlay in "$tmp"/k8s/overlays/*/; do targets+=("overlay-$(basename "$overlay"):$overlay"); done
  targets+=("module-template:$tmp/templates/module/k8s")
  for entry in "${targets[@]}"; do
    name=${entry%%:*}; dir=${entry#*:}
    [ -f "$dir/kustomization.yaml" ] || continue
    stub_kustomize_inputs "$dir"
    kubectl kustomize "$dir" >"$RENDER/$name.yaml" 2>"$RENDER/$name.err" \
      && rm -f "$RENDER/$name.err" \
      || { warn "kustomize render of $name failed: $(head -c 300 "$RENDER/$name.err")"; rm -f "$RENDER/$name.yaml"; }
  done
  ls "$RENDER"/*.yaml >/dev/null 2>&1 || { err "no manifest could be rendered"; finish kube-linter "?" "$REPORT" 2; }
  MOUNT=$RENDER
  TARGETS=(/scan)
else
  info "kubectl not installed: linting raw k8s/base and templates/module/k8s (overlays not rendered)"
  MOUNT=$ROOT
  TARGETS=(/scan/k8s/base /scan/templates/module/k8s)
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
