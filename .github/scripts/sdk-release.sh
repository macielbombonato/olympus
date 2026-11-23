#!/usr/bin/env bash
# Calcula a próxima versão SemVer do olympus-module-sdk a partir de Conventional Commits desde a última tag `sdk-v*`,
# publica a versão imutável (SemVer + Git tag + GitHub Release) e republica a versão móvel `latest` no GitHub Packages
# (apagando a versão `latest` anterior antes do `mvn deploy`, já que o registry retorna 409 em sobrescrita).
#
# Uso local (dry-run do cálculo SemVer):
#   .github/scripts/sdk-release.sh --compute-only
# Uso no GitHub Actions:
#   GH_TOKEN=... MVN_SETTINGS_ARG="..." .github/scripts/sdk-release.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SDK_DIR="$ROOT/platform/olympus-module-sdk"
SDK_POM="$SDK_DIR/pom.xml"
PACKAGE_NAME="net.bombonato.olympus.olympus-module-sdk"
COMPUTE_ONLY=0
DRY_RUN=0
OVERRIDE_VERSION="${OVERRIDE_VERSION:-}"

while [ "$#" -gt 0 ]; do
  case "$1" in
    --compute-only) COMPUTE_ONLY=1 ;;
    --dry-run) DRY_RUN=1 ;;
    *) echo "Uso: $0 [--compute-only] [--dry-run]" >&2; exit 2 ;;
  esac
  shift
done

compute_next_semver() {
  local base_tag major minor patch range bump=patch msg

  if [ -n "$OVERRIDE_VERSION" ]; then
    if ! printf '%s' "$OVERRIDE_VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
      echo "Erro: OVERRIDE_VERSION='$OVERRIDE_VERSION' deve seguir SemVer X.Y.Z." >&2
      exit 1
    fi
    printf '%s\n' "$OVERRIDE_VERSION"
    return
  fi

  base_tag="$(git -C "$ROOT" tag -l 'sdk-v*' --sort=-v:refname | head -n1 || true)"
  if [ -z "$base_tag" ]; then
    # Sem tag anterior: lê a versão base declarada no pom.xml (ex.: 1.0.0) como primeiro release.
    local pom_ver
    pom_ver="$(python3 -c '
import xml.etree.ElementTree as ET, sys
tree = ET.parse(sys.argv[1])
ns = {"m": "http://maven.apache.org/POM/4.0.0"}
el = tree.getroot().find("m:version", ns)
print(el.text.strip() if el is not None and el.text else "1.0.0")
' "$SDK_POM")"
    pom_ver="${pom_ver%-SNAPSHOT}"
    if ! printf '%s' "$pom_ver" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
      pom_ver="1.0.0"
    fi
    printf '%s\n' "$pom_ver"
    return
  fi

  local raw="${base_tag#sdk-v}"
  IFS='.' read -r major minor patch <<<"$raw"
  range="${base_tag}..HEAD"

  # Percorre commits desde a última tag sdk-v*: BREAKING / !: => major; feat => minor; outros => patch.
  while IFS= read -r msg; do
    if printf '%s' "$msg" | grep -Eq '(^BREAKING CHANGE:|^[a-zA-Z0-9_-]+(\([^)]+\))?!:)'; then
      bump=major
      break
    elif printf '%s' "$msg" | grep -Eq '^feat(\([^)]+\))?:'; then
      bump=minor
    fi
  done < <(git -C "$ROOT" log "$range" --format='%B%n---END---' 2>/dev/null || true)

  case "$bump" in
    major) major=$((major + 1)); minor=0; patch=0 ;;
    minor) minor=$((minor + 1)); patch=0 ;;
    patch) patch=$((patch + 1)) ;;
    *) patch=$((patch + 1)) ;;
  esac
  printf '%s.%s.%s\n' "$major" "$minor" "$patch"
}

set_sdk_pom_version() {
  local target_version="$1"
  python3 -c '
import pathlib, re, sys
pom = pathlib.Path(sys.argv[1])
ver = sys.argv[2]
text = pom.read_text(encoding="utf-8")
# Substitui apenas a primeira tag <version> fora de <parent> (versão do próprio artefato SDK).
marker = "</artifactId>"
idx = text.find(marker, text.find("<artifactId>olympus-module-sdk</artifactId>"))
if idx < 0:
    raise SystemExit("artifactId olympus-module-sdk não encontrado")
head, tail = text[:idx], text[idx:]
new_tail, count = re.subn(r"<version>[^<]+</version>", f"<version>{ver}</version>", tail, count=1)
if count != 1:
    raise SystemExit("tag <version> do SDK não encontrada")
pom.write_text(head + new_tail, encoding="utf-8")
' "$SDK_POM" "$target_version"
}

delete_existing_package_version() {
  local repo="$1" version_name="$2" owner owner_type api_base versions_json version_id http_code
  owner="${repo%%/*}"
  owner_type="$(gh api "users/$owner" --jq '.type' 2>/dev/null || echo "User")"
  if [ "$owner_type" = "Organization" ]; then
    api_base="orgs/$owner/packages/maven/$PACKAGE_NAME/versions"
  else
    api_base="user/packages/maven/$PACKAGE_NAME/versions"
  fi

  versions_json="$(gh api "$api_base" 2>/dev/null || true)"
  if [ -z "$versions_json" ] && [ "$owner_type" != "Organization" ]; then
    # Fallback para consulta pública em /users/<owner> caso /user não esteja disponível.
    versions_json="$(gh api "users/$owner/packages/maven/$PACKAGE_NAME/versions" 2>/dev/null || true)"
  fi
  [ -n "$versions_json" ] || return 0

  version_id="$(printf '%s' "$versions_json" | python3 -c '
import json, sys
target = sys.argv[1]
try:
    items = json.load(sys.stdin)
except Exception:
    items = []
if isinstance(items, list):
    for item in items:
        if item.get("name") == target:
            print(item.get("id", ""))
            break
' "$version_name")"

  [ -n "$version_id" ] || return 0

  echo "Removendo versão anterior '$version_name' (id=$version_id) do GitHub Packages..."
  http_code="$(curl -sS -o /tmp/gh-pkg-del.out -w '%{http_code}' -X DELETE \
    -H "Accept: application/vnd.github+json" \
    -H "Authorization: Bearer ${GH_TOKEN}" \
    -H "X-GitHub-Api-Version: 2022-11-28" \
    "https://api.github.com/${api_base}/${version_id}" || echo "000")"

  if [ "$http_code" != "204" ] && [ "$http_code" != "200" ] && [ "$http_code" != "404" ]; then
    echo "ERRO ao remover versão '$version_name' no GitHub Packages (HTTP $http_code):" >&2
    cat /tmp/gh-pkg-del.out >&2 || true
    echo "" >&2
    echo "Dica: o token usado precisa da permissão packages:write / delete:packages." >&2
    echo "Configure o secret SDK_PUBLISH_TOKEN (classic PAT com write:packages, read:packages, delete:packages e repo se privado)." >&2
    exit 1
  fi
}

NEXT_VERSION="$(compute_next_semver)"
echo "Próxima versão SemVer calculada: $NEXT_VERSION"

if [ "$COMPUTE_ONLY" = "1" ]; then
  exit 0
fi

REPO="${GITHUB_REPOSITORY:?GITHUB_REPOSITORY é obrigatório}"
ORIGINAL_POM="$(cat "$SDK_POM")"
cleanup() {
  printf '%s' "$ORIGINAL_POM" > "$SDK_POM"
}
trap cleanup EXIT

MVN_ARGS=(-B -f "$SDK_POM" -DskipTests -Djacoco.skip=true "-Dgithub.repository=${REPO}")
if [ -n "${MAVEN_SETTINGS_FILE:-}" ] && [ -f "${MAVEN_SETTINGS_FILE}" ]; then
  MVN_ARGS+=(-s "$MAVEN_SETTINGS_FILE")
fi

echo "==> [1/4] Publicando versão imutável ${NEXT_VERSION} no GitHub Packages (${REPO})"
set_sdk_pom_version "$NEXT_VERSION"
if [ "$DRY_RUN" = "1" ]; then
  mvn "${MVN_ARGS[@]}" package
else
  mvn "${MVN_ARGS[@]}" deploy
fi

JAR_SEMVER="$SDK_DIR/target/olympus-module-sdk-${NEXT_VERSION}.jar"
TAG_SEMVER="sdk-v${NEXT_VERSION}"

if [ "$DRY_RUN" = "0" ]; then
  echo "==> [2/4] Criando tag ${TAG_SEMVER} e GitHub Release"
  if ! git -C "$ROOT" rev-parse -q --verify "refs/tags/${TAG_SEMVER}" >/dev/null; then
    git -C "$ROOT" tag -a "$TAG_SEMVER" -m "Olympus Module SDK ${NEXT_VERSION}"
    git -C "$ROOT" push origin "$TAG_SEMVER"
  fi
  if ! gh release view "$TAG_SEMVER" --repo "$REPO" >/dev/null 2>&1; then
    gh release create "$TAG_SEMVER" "$JAR_SEMVER" "$SDK_POM#olympus-module-sdk-${NEXT_VERSION}.pom" \
      --repo "$REPO" \
      --title "Olympus Module SDK ${NEXT_VERSION}" \
      --generate-notes
  fi
fi

echo "==> [3/4] Republicando tag móvel 'latest' no GitHub Packages"
if [ "$DRY_RUN" = "0" ]; then
  delete_existing_package_version "$REPO" "latest"
fi
set_sdk_pom_version "latest"
if [ "$DRY_RUN" = "1" ]; then
  mvn "${MVN_ARGS[@]}" package
else
  mvn "${MVN_ARGS[@]}" deploy
fi

JAR_LATEST="$SDK_DIR/target/olympus-module-sdk-latest.jar"
if [ "$DRY_RUN" = "0" ]; then
  echo "==> [4/4] Atualizando GitHub Release móvel 'sdk-latest' (apontando para ${NEXT_VERSION})"
  git -C "$ROOT" tag -f sdk-latest HEAD
  git -C "$ROOT" push -f origin sdk-latest
  if gh release view sdk-latest --repo "$REPO" >/dev/null 2>&1; then
    gh release edit sdk-latest --repo "$REPO" \
      --title "Olympus Module SDK (latest -> ${NEXT_VERSION})" \
      --notes "Snapshot móvel do último commit na \`main\`. Versão SemVer equivalente: \`${NEXT_VERSION}\` (\`${TAG_SEMVER}\`)."
    gh release upload sdk-latest "$JAR_LATEST" "$SDK_POM#olympus-module-sdk-latest.pom" --repo "$REPO" --clobber
  else
    gh release create sdk-latest "$JAR_LATEST" "$SDK_POM#olympus-module-sdk-latest.pom" \
      --repo "$REPO" \
      --title "Olympus Module SDK (latest -> ${NEXT_VERSION})" \
      --notes "Snapshot móvel do último commit na \`main\`. Versão SemVer equivalente: \`${NEXT_VERSION}\` (\`${TAG_SEMVER}\`)."
  fi
fi

if [ -n "${GITHUB_OUTPUT:-}" ]; then
  {
    echo "semver=$NEXT_VERSION"
    echo "tag=$TAG_SEMVER"
  } >> "$GITHUB_OUTPUT"
fi

echo "SDK publicado com sucesso: SemVer=${NEXT_VERSION} e latest."
