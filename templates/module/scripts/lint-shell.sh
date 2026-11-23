#!/usr/bin/env bash
# Valida sintaxe (bash -n) e lint (ShellCheck) de todos os scripts *.sh do módulo.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=../quality/lib/common.sh
. "$ROOT/quality/lib/common.sh"
cd "$ROOT"

FILES=()
while IFS= read -r f; do FILES+=("$f"); done < <(
  find "$ROOT" \( -name node_modules -o -name target -o -name .tmp -o -name .git -o -path "$REPORTS_DIR" \) -prune -o \
    -type f -name '*.sh' -print | sed "s|^$ROOT/||" | sort)
[ "${#FILES[@]}" -gt 0 ] || { info "nenhum script .sh encontrado"; exit 0; }

step "bash -n (${#FILES[@]} arquivos)"
rc=0
for f in "${FILES[@]}"; do bash -n "$f" || { err "erro de sintaxe: $f"; rc=1; }; done

step "ShellCheck"
if have shellcheck; then
  shellcheck -x -S warning "${FILES[@]}" || rc=1
elif have docker && docker info >/dev/null 2>&1; then
  docker run --rm -v "$ROOT:/mnt:ro" -w /mnt "$SHELLCHECK_IMAGE" -x -S warning "${FILES[@]}" || rc=1
else
  warn "shellcheck indisponível (sem binário nem Docker) — apenas bash -n foi executado"
fi
[ "$rc" = 0 ] && printf '%sPASS%s shell lint\n' "$C_GREEN" "$C_OFF"
exit "$rc"
