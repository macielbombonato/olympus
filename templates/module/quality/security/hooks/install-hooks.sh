#!/usr/bin/env bash
# Instalador opt-in do hook Git pre-commit (bloqueia vazamento de segredos com Gitleaks nos arquivos staged).
set -euo pipefail
ROOT="$(git rev-parse --show-toplevel)"
HOOKS="$(git rev-parse --git-path hooks)"
SRC="$ROOT/quality/security/hooks/pre-commit"
DEST="$HOOKS/pre-commit"
mkdir -p "$HOOKS"

if [ "${1:-}" = "--uninstall" ]; then
  if [ -L "$DEST" ] && [ "$(readlink "$DEST")" = "$SRC" ]; then
    rm "$DEST"
    [ -f "$DEST.backup" ] && mv "$DEST.backup" "$DEST"
    echo "hook pre-commit removido"
  else
    echo "hook pre-commit não pertence a este módulo; nada alterado"
  fi
  exit 0
fi

if [ -e "$DEST" ] && [ ! -L "$DEST" ]; then
  mv "$DEST" "$DEST.backup"
  echo "hook anterior salvo em $DEST.backup"
fi
ln -sf "$SRC" "$DEST"
chmod +x "$SRC"
echo "instalado: $DEST -> $SRC (Gitleaks em alterações staged)"
