#!/usr/bin/env bash
# Atalho para os checks de segurança em build-time do módulo (quality/security/build-time.sh).
#   scripts/security-check.sh             # fast (gitleaks, semgrep, hadolint, iac, kube-linter, npm-audit)
#   scripts/security-check.sh --heavy     # inclui Dependency-Check, OSV, SpotBugs/FindSecBugs, Trivy imagem, SBOM
set -euo pipefail
exec "$(cd "$(dirname "$0")/.." && pwd)/quality/security/build-time.sh" "$@"
