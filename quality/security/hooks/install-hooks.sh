#!/usr/bin/env bash
# Opt-in installer for the repository git hooks in quality/security/hooks/ (never run automatically).
#   quality/security/hooks/install-hooks.sh            # install pre-commit (keeps a backup of an existing hook)
#   quality/security/hooks/install-hooks.sh --uninstall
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
    echo "pre-commit hook removed"
  else
    echo "pre-commit hook is not the Olympus one; nothing to do"
  fi
  exit 0
fi

if [ -e "$DEST" ] && [ ! -L "$DEST" ]; then
  mv "$DEST" "$DEST.backup"
  echo "existing hook saved as $DEST.backup"
fi
ln -sf "$SRC" "$DEST"
chmod +x "$SRC"
echo "installed: $DEST -> $SRC (gitleaks on staged changes)"
