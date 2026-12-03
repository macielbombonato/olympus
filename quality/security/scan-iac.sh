#!/usr/bin/env bash
# IaC / configuration scan:
#   1. Trivy `config` (Docker) over the repository: Kubernetes manifests (k8s/base, k8s/components, k8s/examples,
#      templates/module/k8s), Dockerfiles, Kustomize files. k8s/overlays is ALWAYS excluded from this raw pass: its
#      files are strategic-merge/JSON patches (partial Deployments without the base securityContext), so scanned as
#      standalone manifests they only produce false positives (KSV-0014, KSV-0118).
#   2. Trivy `config` over the RENDERED Kustomize overlays (k8s/overlays/*) and the module template
#      (templates/module/k8s), i.e. base + patches exactly as `kubectl apply -k` would apply them. kubectl is
#      required whenever Trivy runs (missing kubectl or a render failure is an error, never a silent skip).
#      kube-linter (scan-kube-linter.sh) lints the same rendered manifests with Kubernetes best-practice checks.
#   3. scripts/check-prod-guards.sh (no Docker needed): the mock OIDC and an http:// SSO issuer must stay out of docker-compose.gcp.yml,
#      k8s/, deploy/ and the production .env examples.
#   4. Docker Compose policy check (`docker compose config` + jq; Trivy has no Compose scanner): privileged,
#      host namespaces, docker.sock mounts, unconfined seccomp/apparmor, dangerous capabilities, host port 8080
#      (reserved on dev machines), databases published on every interface, third-party images without a pinned tag.
# Reports: quality/reports/iac/{trivy-config.json,trivy-config-rendered.json,compose-findings.json}
# IAC_SKIP_TRIVY=1 runs only the Compose policy check (no Docker daemon / Trivy needed): used by quality/battery on hosts
# where Docker or the Trivy binary is unavailable.
set -euo pipefail
. "$(dirname "$0")/../lib/common.sh"
validate_severity; require_cmd jq

OUT=$(report_dir iac)
MIN=$(sev_rank "$SEVERITY")
SEVS=$(severities_at_or_above "$SEVERITY")
TOTAL=0 ERROR=0

trivy_config() { # trivy_config <host-dir> <report-name> [extra trivy args...]
  local dir=$1 name=$2; shift 2
  local rc=0
  docker run --rm -v "$dir:/scan:ro" -v "$OUT:/out" -v olympus-trivy-cache:/root/.cache/trivy \
    -v "$QUALITY_ROOT/security/config/trivyignore:/trivyignore:ro" \
    "$TRIVY_IMAGE" config --quiet --exit-code 0 --severity "$SEVS" --ignorefile /trivyignore \
    --format json --output "/out/$name" "$@" /scan || rc=$?
  if ! jq -e '.' "$OUT/$name" >/dev/null 2>&1; then err "trivy config failed on $dir (exit $rc)"; ERROR=1; return; fi
  local n
  n=$(jq '[.Results[]? | .Misconfigurations[]? | select(.Status == "FAIL")] | length' "$OUT/$name")
  jq -r '.Results[]? | .Target as $t | .Misconfigurations[]? | select(.Status == "FAIL")
         | "    \(.Severity)\t\(.ID)\t\($t)\t\(.Title)"' "$OUT/$name" | head_lines 40
  TOTAL=$((TOTAL + n))
}

if [ "${IAC_SKIP_TRIVY:-0}" = 1 ]; then
  info "IAC_SKIP_TRIVY=1: Trivy config scan skipped (run it separately); the Compose policy check still runs"
elif have docker && docker info >/dev/null 2>&1; then
  step "Trivy config — repository, k8s/overlays excluded ($TRIVY_IMAGE, severities $SEVS)"
  trivy_config "$ROOT" trivy-config.json \
    --skip-dirs node_modules --skip-dirs frontend/node_modules --skip-dirs .tmp --skip-dirs quality/reports \
    --skip-dirs '**/target' --skip-dirs k8s/overlays

  if ! have kubectl; then
    err "kubectl is required to render k8s/overlays/* for the Trivy config scan (overlays are never scanned raw)"
    ERROR=1
  else
    RENDER="$OUT/rendered"; rm -rf "$RENDER"; mkdir -p "$RENDER"
    tmp=$(mktemp -d)
    cp -R "$ROOT/k8s" "$tmp/k8s"
    mkdir -p "$tmp/templates" && cp -R "$ROOT/templates/module" "$tmp/templates/module"
    targets=()
    for overlay in "$tmp"/k8s/overlays/*/; do targets+=("$(basename "$overlay"):$overlay"); done
    targets+=("module-template:$tmp/templates/module/k8s")
    for entry in "${targets[@]}"; do
      name=${entry%%:*}; dir=${entry#*:}
      [ -f "$dir/kustomization.yaml" ] || continue
      # Overlays reference gitignored secrets (secrets.env, jwt-private-key.pem): render a stubbed copy.
      stub_kustomize_inputs "$dir"
      if kubectl kustomize "$dir" >"$RENDER/$name.yaml" 2>"$RENDER/$name.err"; then
        rm -f "$RENDER/$name.err"
      else
        err "kustomize render of '$name' failed: $(head -c 300 "$RENDER/$name.err")"; rm -f "$RENDER/$name.yaml"
        ERROR=1
      fi
    done
    rm -rf "$tmp"
    if ls "$RENDER"/*.yaml >/dev/null 2>&1; then
      step "Trivy config — rendered Kustomize ($(cd "$RENDER" && printf '%s ' ./*.yaml))"
      trivy_config "$RENDER" trivy-config-rendered.json
    else
      err "no Kustomize directory could be rendered"; ERROR=1
    fi
  fi
else
  err "Docker daemon not reachable: Trivy config scan skipped"; ERROR=1
fi

step "Production guards (mock OIDC out of prod; scripts/check-prod-guards.sh, no Docker needed)"
if ! "$ROOT/scripts/check-prod-guards.sh"; then err "check-prod-guards.sh falhou"; TOTAL=$((TOTAL + 1)); fi

step "Docker Compose policy check"
# quality/runner/docker-compose.yml fica FORA desta lista de propósito: o quality runner monta o docker.sock do
# hospedeiro por desenho (Docker-outside-of-Docker para orquestrar os scanners) e é ferramenta local de desenvolvimento,
# não parte da stack do Olympus. Risco e mitigações: no próprio arquivo e em quality/runner/README.md. Não o inclua aqui
# nem relaxe a regra de docker.sock abaixo para nenhum outro Compose.
COMPOSE_SETS=("docker-compose.yml" "docker-compose.yml quality/security/docker-compose.security-scan.yml"
              "templates/module/docker-compose.yml"
              "quality/sonarqube/docker-compose.yml" "quality/security/runtime/docker-compose.yml")
FINDINGS="$OUT/compose-findings.json"
echo '[]' >"$FINDINGS"
if have docker; then
  for set in "${COMPOSE_SETS[@]}"; do
    args=(); for f in $set; do [ -f "$ROOT/$f" ] && args+=(-f "$ROOT/$f"); done
    [ "${#args[@]}" -gt 0 ] || continue
    if ! json=$(cd "$ROOT" && docker compose --profile mock-oidc "${args[@]}" config --format json 2>/dev/null); then
      warn "docker compose config failed for: $set"; ERROR=1; continue
    fi
    jq --arg set "$set" '[.services | to_entries[] | .key as $svc | .value as $s | (
        (if $s.privileged == true then {sev:"HIGH", rule:"privileged", msg:"privileged: true"} else empty end),
        (if ($s.network_mode // "") == "host" then {sev:"HIGH", rule:"host-network", msg:"network_mode: host"} else empty end),
        (if ($s.pid // "") == "host" or ($s.ipc // "") == "host" then {sev:"HIGH", rule:"host-namespace", msg:"pid/ipc: host"} else empty end),
        ($s.volumes // [] | .[] | select((.source // "") | test("docker\\.sock$"))
           | {sev:"HIGH", rule:"docker-socket", msg:"mounts \(.source)"}),
        ($s.security_opt // [] | .[] | select(test("unconfined"))
           | {sev:"HIGH", rule:"unconfined", msg:"security_opt \(.)"}),
        ($s.cap_add // [] | .[] | select(. == "ALL" or . == "SYS_ADMIN" or . == "NET_ADMIN" or . == "SYS_PTRACE")
           | {sev:"HIGH", rule:"capability", msg:"cap_add \(.)"}),
        ($s.ports // [] | .[] | select((.published // "" | tostring) == "8080")
           | {sev:"HIGH", rule:"host-port-8080", msg:"publishes host port 8080 (reserved for another local app)"}),
        ($s.ports // [] | .[] | select((.target == 5432 or .target == 3306 or .target == 6379 or .target == 27017)
              and ((.host_ip // "") == "" or .host_ip == "0.0.0.0"))
           | {sev:"MEDIUM", rule:"db-port-all-interfaces", msg:"database port \(.target) published on all interfaces (host \(.published))"}),
        (if ($s.build == null) and (($s.image // "") | test(":latest$") or (test(":") | not))
           then {sev:"MEDIUM", rule:"unpinned-image", msg:"image \($s.image) has no pinned tag"} else empty end)
      ) | . + {compose:$set, service:$svc}]' <<<"$json" >"$OUT/compose-set.json"
    jq -s 'add | unique' "$FINDINGS" "$OUT/compose-set.json" >"$OUT/compose-merged.json" && mv "$OUT/compose-merged.json" "$FINDINGS"
  done
  rm -f "$OUT/compose-set.json"
  jq -r '.[] | "    \(.sev)\t\(.rule)\t\(.compose) :: \(.service)\t\(.msg)"' "$FINDINGS"
  n=$(jq --argjson min "$MIN" 'def rank: if . == "CRITICAL" then 4 elif . == "HIGH" then 3 elif . == "MEDIUM" then 2 else 1 end;
        [.[] | select((.sev | rank) >= $min)] | length' "$FINDINGS")
  TOTAL=$((TOTAL + n))
else
  err "docker CLI not found: Compose policy check skipped"; ERROR=1
fi

[ "$ERROR" = 0 ] || [ "$TOTAL" -gt 0 ] || finish iac "?" "$OUT" 2
finish iac "$TOTAL" "$OUT"
