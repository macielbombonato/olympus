#!/usr/bin/env bash
# Gera um repositório independente e completo de módulo Olympus a partir de templates/module.
#
# Uso:
#   scripts/new-module.sh <dest-dir> <key> [port] [route-prefix]
#
# Exemplos:
#   scripts/new-module.sh ../olympus-billing billing 8091
#   scripts/new-module.sh ../olympus-hr hr-portal 8092 rh
#
# <key> segue a regra do registry ^[a-z][a-z0-9-]{1,39}$. [route-prefix] assume <key> quando omitido.
# Gera: código Java + Flyway + UI iframe + testes de isolamento + gate JaCoCo (>=90% linhas / >=80% branches)
#       + Dockerfile/Compose consumindo olympus-module-sdk `latest` do GitHub Packages + pasta quality/ completa
#       (Gitleaks, Semgrep, Hadolint, IaC/Compose, kube-linter, Dependency-Check, OSV, SpotBugs, Trivy, SBOM,
#       DAST/runtime pelo gateway, SonarQube opcional) + workflow .github/workflows/module-ci.yml + k8s/.
set -euo pipefail

usage() {
  echo "uso: $0 <dest-dir> <key> [port] [route-prefix]" >&2
  exit 2
}

[[ $# -ge 2 && $# -le 4 ]] || usage
DEST="$1"
KEY="$2"
PORT="${3:-8090}"
PREFIX="${4:-$KEY}"

if [[ ! "$KEY" =~ ^[a-z][a-z0-9-]{1,39}$ ]]; then
  echo "erro: key '$KEY' deve casar com ^[a-z][a-z0-9-]{1,39}\$ (minúsculas, dígitos, hífen)" >&2
  exit 2
fi
if [[ ! "$PREFIX" =~ ^[a-z][a-z0-9-]{1,39}$ ]]; then
  echo "erro: route-prefix '$PREFIX' deve casar com ^[a-z][a-z0-9-]{1,39}\$" >&2
  exit 2
fi
if [[ ! "$PORT" =~ ^[0-9]{2,5}$ ]]; then
  echo "erro: port '$PORT' deve ser numérica" >&2
  exit 2
fi
if [[ -e "$DEST" && -n "$(ls -A "$DEST" 2>/dev/null)" ]]; then
  echo "erro: destino '$DEST' já existe e não está vazio" >&2
  exit 1
fi
command -v perl >/dev/null || { echo "erro: perl é obrigatório" >&2; exit 1; }

REPO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${OLYMPUS_MODULE_TEMPLATE:-$REPO/templates/module}"
if [[ ! -f "$SRC/pom.xml" ]]; then
  echo "erro: template de módulo não encontrado em $SRC (defina OLYMPUS_MODULE_TEMPLATE se necessário)" >&2
  exit 1
fi

UPPER="$(printf '%s' "$KEY" | tr '[:lower:]-' '[:upper:]_')"
PKG="$(printf '%s' "$KEY" | tr -d '-')"
PASCAL="$(printf '%s' "$KEY" | perl -pe 's/(^|-)([a-z0-9])/\U$2/g')"
CAMEL="$(printf '%s' "$PASCAL" | perl -pe 's/^(.)/\l$1/')"
TITLE="$(printf '%s' "$KEY" | perl -pe 's/(^|-)([a-z0-9])/($1 ? " " : "") . uc($2)/ge')"
DBNAME="$(printf '%s' "$KEY" | tr '-' '_')"

mkdir -p "$DEST"
DEST="$(cd "$DEST" && pwd)"
(cd "$SRC" && tar --exclude='./target' --exclude='./quality/reports' -cf - .) | (cd "$DEST" && tar -xf -)

for base in "$DEST/src/main/java/net/bombonato/olympus" "$DEST/src/test/java/net/bombonato/olympus"; do
  if [[ -d "$base/example" && "$PKG" != "example" ]]; then
    mv "$base/example" "$base/$PKG"
  fi
done
find "$DEST/src" -type f -name 'Example*.java' | while read -r f; do
  mv "$f" "$(dirname "$f")/${PASCAL}$(basename "$f" | sed 's/^Example//')"
done

export KEY PREFIX UPPER PKG PASCAL CAMEL TITLE PORT DBNAME
# shellcheck disable=SC2016 # perl program: $ENV{...} is perl, not shell
RENAME='
  s/net\.bombonato\.olympus\.example\b/net.bombonato.olympus.$ENV{PKG}/g;
  s{\.routePrefix\("example"\)}{.routePrefix("$ENV{PREFIX}")}g;
  s{jsonPath\("\$\.routePrefix"\)\.value\("example"\)}{jsonPath("\$.routePrefix").value("$ENV{PREFIX}")}g;
  s{\bMODULE_ROUTE_PREFIX(=|:-)example\b}{MODULE_ROUTE_PREFIX$1$ENV{PREFIX}}g;
  s{\bMODULE_KEY(=|:-)example\b}{MODULE_KEY$1$ENV{KEY}}g;
  s{\bolympus-example-module\b}{olympus-$ENV{KEY}-module}g;
  s{\bolympus-example-sonar\b}{olympus-$ENV{KEY}-sonar}g;
  s{\bolympus-example\b}{olympus-$ENV{KEY}}g;
  s{Olympus module example}{Olympus module $ENV{KEY}}g;
  s{\bexample-sonar\b}{$ENV{KEY}-sonar}g;
  s{\bexample-db\b}{$ENV{KEY}-db}g;
  s{\bexample-private\b}{$ENV{KEY}-private}g;
  s{(:5432/)example\b}{$1$ENV{DBNAME}}g;
  s/\b(DB_NAME|DB_USER|DB_USERNAME)(:-|=|:)example\b/$1$2$ENV{DBNAME}/g;
  s/\bjdbc:h2:mem:example\b/jdbc:h2:mem:$ENV{DBNAME}/g;
  s/\bexample-module\b/$ENV{KEY}-module/g;
  s{/api/modules/example/}{/api/modules/$ENV{PREFIX}/}g;
  s{/m/example/}{/m/$ENV{PREFIX}/}g;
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
    -o -name '*.properties' -o -name '*.env.example' -o -name '*.sh' -o -name '*.toml' \) |
  while IFS= read -r f; do
    perl -pi -e "$RENAME" "$f"
  done
perl -0pi -e 's/\n?<!-- template-only -->.*?<!-- \/template-only -->\n?/\n/gs' "$DEST/README.md"

find "$DEST" -type f \( -name '*.sh' -o -name 'pre-commit' \) | while IFS= read -r f; do chmod +x "$f"; done

echo "Módulo '$KEY' gerado em $DEST"
echo "  Pacote Java   : net.bombonato.olympus.$PKG"
echo "  Permissões    : ${UPPER}_*"
echo "  Rota Gateway  : /api/modules/$PREFIX/**  (registrar base URL http://$KEY-module:$PORT)"
echo "  Porta no host : nenhuma (acesso exclusivo via olympus-net / gateway; debug: docker-compose.debug.yml)"
echo "  Banco próprio : PostgreSQL $KEY-db, database $DBNAME, volume $KEY-db-data, rede interna $KEY-private"
echo "  SDK           : net.bombonato.olympus:olympus-module-sdk:\${olympus.sdk.version} (padrão: latest no GitHub Packages)"
echo "  Qualidade     : scripts/verify.sh · quality/security/ · quality/sonarqube/ · .github/workflows/module-ci.yml"
echo
echo "Próximos passos:"
echo "  cd $DEST"
echo "  cp .env.example .env    # preencha GITHUB_TOKEN (read:packages) ou MAVEN_SETTINGS_FILE e DB_PASSWORD"
echo "  git init && git add . && git commit -m 'chore: initial $KEY module'"
echo "  docker compose up -d --build"
echo "  docker compose logs -f $KEY-module   # confirme 'Register in Olympus with base URL: http://$KEY-module:$PORT'"
echo "Depois renomeie o domínio de exemplo 'tasks' para o seu negócio e registre em Módulos -> Registrar módulo."
