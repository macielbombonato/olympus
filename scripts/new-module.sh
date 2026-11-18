#!/usr/bin/env bash
# Scaffold a new, self-contained Olympus module from modules/example-module.
#
#   scripts/new-module.sh <dest-dir> <key> [port]
#
#   scripts/new-module.sh ~/code/olympus-billing billing 8091
#
# <key> follows the registry rule ^[a-z][a-z0-9-]{1,39}$ and becomes the module key AND route prefix.
# Renames: Java package, class names, Maven artifact, compose project/service/container, permission prefix
# (EXAMPLE_ -> <KEY>_), UI title and the HTTP port (default 8090). The result does not depend on this repo:
# put it in its own Git repository and start it with its own `docker compose up -d --build`.
# The generated compose publishes no host port (only olympus-net); docker-compose.debug.yml is the opt-in override.
set -euo pipefail

usage() {
  echo "usage: $0 <dest-dir> <key> [port]" >&2
  exit 2
}

[[ $# -ge 2 && $# -le 3 ]] || usage
DEST="$1"
KEY="$2"
PORT="${3:-8090}"

if [[ ! "$KEY" =~ ^[a-z][a-z0-9-]{1,39}$ ]]; then
  echo "error: key '$KEY' must match ^[a-z][a-z0-9-]{1,39}\$ (lowercase, digits, dashes)" >&2
  exit 2
fi
if [[ ! "$PORT" =~ ^[0-9]{2,5}$ ]]; then
  echo "error: port '$PORT' is not a number" >&2
  exit 2
fi
if [[ -e "$DEST" && -n "$(ls -A "$DEST" 2>/dev/null)" ]]; then
  echo "error: destination '$DEST' already exists and is not empty" >&2
  exit 1
fi
command -v perl >/dev/null || { echo "error: perl is required" >&2; exit 1; }

SRC="$(cd "$(dirname "$0")/../modules/example-module" && pwd)"

UPPER="$(printf '%s' "$KEY" | tr 'a-z-' 'A-Z_')"
PKG="$(printf '%s' "$KEY" | tr -d '-')"
PASCAL="$(printf '%s' "$KEY" | perl -pe 's/(^|-)([a-z0-9])/\U$2/g')"
CAMEL="$(printf '%s' "$PASCAL" | perl -pe 's/^(.)/\l$1/')"
TITLE="$(printf '%s' "$KEY" | perl -pe 's/(^|-)([a-z0-9])/($1 ? " " : "") . uc($2)/ge')"

mkdir -p "$DEST"
DEST="$(cd "$DEST" && pwd)"
(cd "$SRC" && tar --exclude='./target' -cf - .) | (cd "$DEST" && tar -xf -)

for base in "$DEST/src/main/java/net/bombonato/olympus" "$DEST/src/test/java/net/bombonato/olympus"; do
  if [[ -d "$base/example" && "$PKG" != "example" ]]; then
    mv "$base/example" "$base/$PKG"
  fi
done
find "$DEST/src" -type f -name 'Example*.java' | while read -r f; do
  mv "$f" "$(dirname "$f")/${PASCAL}$(basename "$f" | sed 's/^Example//')"
done

export KEY UPPER PKG PASCAL CAMEL TITLE PORT
RENAME='
  s/net\.bombonato\.olympus\.example\b/net.bombonato.olympus.$ENV{PKG}/g;
  s/\bexample-module\b/$ENV{KEY}-module/g;
  s{/api/modules/example/}{/api/modules/$ENV{KEY}/}g;
  s{/m/example/}{/m/$ENV{KEY}/}g;
  s/"example"/"$ENV{KEY}"/g;
  s/`(key=)?example`/`$1$ENV{KEY}`/g;
  s/\bEXAMPLE_/$ENV{UPPER}_/g;
  s/\bEXAMPLE\b/$ENV{UPPER}/g;
  s/Example Tasks/$ENV{TITLE}/g;
  s/Example(?=[A-Z])/$ENV{PASCAL}/g;
  s/\bExample\b/$ENV{TITLE}/g;
  s/\bexamplePerm\b/$ENV{CAMEL}Perm/g;
  s/\bexample\(\)/$ENV{CAMEL}()/g;
  s/\b8090\b/$ENV{PORT}/g;
'
find "$DEST" -type f \( -name '*.java' -o -name '*.yml' -o -name '*.yaml' -o -name '*.xml' -o -name '*.js' \
    -o -name '*.html' -o -name '*.md' -o -name 'Dockerfile' -o -name '.dockerignore' -o -name '.gitignore' \) |
  while IFS= read -r f; do
    perl -pi -e "$RENAME" "$f"
  done

echo "Created module '$KEY' in $DEST"
echo "  Java package : net.bombonato.olympus.$PKG"
echo "  Permissions  : ${UPPER}_*"
echo "  Route        : /api/modules/$KEY/**  (register base URL http://$KEY-module:$PORT)"
echo "  Host port    : none (reachable only on olympus-net, via the gateway; debug: docker-compose.debug.yml)"
echo
echo "Next steps:"
echo "  cd $DEST && git init && git add . && git commit -m 'Initial $KEY module'"
echo "  docker compose up -d --build      # needs the platform running (network olympus-net)"
echo "Then rename the sample 'tasks' domain to your own and register the module under Modules → Register."
