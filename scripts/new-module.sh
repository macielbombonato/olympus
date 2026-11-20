#!/usr/bin/env bash
# Scaffold a new, self-contained Olympus module from the in-repo template templates/module.
#
#   scripts/new-module.sh <dest-dir> <key> [port]
#
#   scripts/new-module.sh ~/code/olympus-billing billing 8091
#
# <key> follows the registry rule ^[a-z][a-z0-9-]{1,39}$ and becomes the module key AND route prefix.
# Renames: Java package, class names, Maven artifact, compose project/service/container, permission prefix
# (EXAMPLE_ -> <KEY>_), UI title, HTTP port (default 8090) and the module database (<key>-db service, database
# <key> with - -> _, volume <key>-db-data, private network <key>-private). The result does not depend on this repo:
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

REPO="$(cd "$(dirname "$0")/.." && pwd)"
SDK_DIR="$REPO/platform/olympus-module-sdk"
SRC="${OLYMPUS_MODULE_TEMPLATE:-$REPO/templates/module}"
if [[ ! -f "$SRC/pom.xml" ]]; then
  echo "error: module template not found at $SRC (expected templates/module; override with OLYMPUS_MODULE_TEMPLATE)" >&2
  exit 1
fi

UPPER="$(printf '%s' "$KEY" | tr 'a-z-' 'A-Z_')"
PKG="$(printf '%s' "$KEY" | tr -d '-')"
PASCAL="$(printf '%s' "$KEY" | perl -pe 's/(^|-)([a-z0-9])/\U$2/g')"
CAMEL="$(printf '%s' "$PASCAL" | perl -pe 's/^(.)/\l$1/')"
TITLE="$(printf '%s' "$KEY" | perl -pe 's/(^|-)([a-z0-9])/($1 ? " " : "") . uc($2)/ge')"
DBNAME="$(printf '%s' "$KEY" | tr '-' '_')"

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

export KEY UPPER PKG PASCAL CAMEL TITLE PORT DBNAME SDK_DIR
RENAME='
  s/net\.bombonato\.olympus\.example\b/net.bombonato.olympus.$ENV{PKG}/g;
  s/\bexample-db\b/$ENV{KEY}-db/g;
  s/\bexample-private\b/$ENV{KEY}-private/g;
  s{(:5432/)example\b}{$1$ENV{DBNAME}}g;
  s/\b(DB_NAME|DB_USER|DB_USERNAME)(:-|=|:)example\b/$1$2$ENV{DBNAME}/g;
  s/\bjdbc:h2:mem:example\b/jdbc:h2:mem:$ENV{DBNAME}/g;
  s{\$\{OLYMPUS_SDK_DIR:-\.\./\.\./platform/olympus-module-sdk\}}{\${OLYMPUS_SDK_DIR:-$ENV{SDK_DIR}}}g;
  s/\bexample-module\b/$ENV{KEY}-module/g;
  s{/api/modules/example/}{/api/modules/$ENV{KEY}/}g;
  s{/m/example/}{/m/$ENV{KEY}/}g;
  s/"example"/"$ENV{KEY}"/g;
  s/'"'"'example'"'"'/'"'"'$ENV{KEY}'"'"'/g;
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
    -o -name '*.html' -o -name '*.md' -o -name 'Dockerfile' -o -name '.dockerignore' -o -name '.gitignore' \
    -o -name '*.properties' -o -name '.env.example' \) |
  while IFS= read -r f; do
    perl -pi -e "$RENAME" "$f"
  done
perl -0pi -e 's/\n?<!-- template-only -->.*?<!-- \/template-only -->\n?/\n/gs' "$DEST/README.md"

echo "Created module '$KEY' in $DEST"
echo "  Java package : net.bombonato.olympus.$PKG"
echo "  Permissions  : ${UPPER}_*"
echo "  Route        : /api/modules/$KEY/**  (register base URL http://$KEY-module:$PORT)"
echo "  Host port    : none (reachable only on olympus-net, via the gateway; debug: docker-compose.debug.yml)"
echo "  Database     : own PostgreSQL service $KEY-db, database $DBNAME, volume $KEY-db-data,"
echo "                 private network $KEY-private (not on olympus-net); migrations in src/main/resources/db/migration"
echo "  SDK          : net.bombonato.olympus:olympus-module-sdk, Docker build context $SDK_DIR"
echo "                 (override with OLYMPUS_SDK_DIR in .env, or use GitHub Packages — see docs/adr/0009)"
echo
echo "Next steps:"
echo "  mvn -f $SDK_DIR/pom.xml install   # once, so a local 'mvn verify' finds the SDK"
echo "  cd $DEST && cp .env.example .env && git init && git add . && git commit -m 'Initial $KEY module'"
echo "  docker compose up -d --build      # needs the platform running (network olympus-net)"
echo "  docker compose logs $KEY-module | grep 'Register in Olympus'"
echo "Then rename the sample 'tasks' domain to your own and register the module under Modules → Register."
