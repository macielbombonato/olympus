#!/usr/bin/env bash
# Syntax-checks (bash -n) and lints (ShellCheck: host binary or the pinned Docker image) every tracked *.sh.
#   scripts/lint-shell.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
. "$ROOT/quality/lib/common.sh"
cd "$ROOT"

FILES=()
while IFS= read -r f; do FILES+=("$f"); done < <(
  { git ls-files '*.sh' 2>/dev/null; git ls-files --others --exclude-standard '*.sh' 2>/dev/null; } | sort -u)
[ "${#FILES[@]}" -gt 0 ] || { info "no shell scripts"; exit 0; }

step "bash -n (${#FILES[@]} files)"
rc=0
for f in "${FILES[@]}"; do bash -n "$f" || { err "syntax error: $f"; rc=1; }; done

step "ShellCheck"
if have shellcheck; then
  shellcheck -x -S warning "${FILES[@]}" || rc=1
elif have docker && docker info >/dev/null 2>&1; then
  docker run --rm -v "$ROOT:/mnt:ro" -w /mnt "$SHELLCHECK_IMAGE" -x -S warning "${FILES[@]}" || rc=1
else
  warn "shellcheck not available (no binary, no Docker) — only bash -n was run"
fi
[ "$rc" = 0 ] && printf '%sPASS%s shell lint\n' "$C_GREEN" "$C_OFF"
exit "$rc"
