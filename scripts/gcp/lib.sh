#!/usr/bin/env bash
# Funções comuns dos scripts que rodam NA VM (source "$(dirname "$0")/lib.sh"). Não executar diretamente.
# Sem segredos aqui: tudo vem de .env, do Secret Manager ou do servidor de metadados da VM.

OLYMPUS_HOME="${OLYMPUS_HOME:-/opt/olympus}"           # raiz do deploy na VM
REPO_DIR="${REPO_DIR:-$OLYMPUS_HOME/olympus}"          # clone deste repositório
MODULES_DIR="${MODULES_DIR:-$OLYMPUS_HOME/modules}"    # clones dos módulos (um repo por pasta)
ENV_SECRET="${ENV_SECRET:-olympus-env}"                # segredo (Secret Manager) com o .env de produção
GIT_SECRET="${GIT_SECRET:-olympus-git-token}"          # segredo opcional com token HTTPS para repos privados

log()  { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*"; }
warn() { printf '[%s] AVISO: %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
die()  { printf '[%s] ERRO: %s\n' "$(date +%H:%M:%S)" "$*" >&2; exit 1; }

# Lê um atributo de metadados da VM (ex.: olympus-bucket); vazio se não existir ou fora do GCE.
meta_attr() {
  curl -fsS -H 'Metadata-Flavor: Google' \
    "http://metadata.google.internal/computeMetadata/v1/instance/attributes/$1" 2>/dev/null || true
}

# Lê KEY de um arquivo .env sem executá-lo (remove aspas simples/duplas externas). Uso: env_get KEY [arquivo]
env_get() {
  local file="${2:-$REPO_DIR/.env}"
  [ -f "$file" ] || return 0
  sed -n "s/^$1=//p" "$file" | tail -n 1 | sed -e "s/^'\(.*\)'$/\1/" -e 's/^"\(.*\)"$/\1/'
}

# Token HTTPS para git (repos privados): variável GIT_TOKEN, .env ou Secret Manager. Vazio = clone anônimo.
git_token() {
  if [ -n "${GIT_TOKEN:-}" ]; then printf '%s' "$GIT_TOKEN"; return 0; fi
  local t
  t="$(env_get GIT_TOKEN)"
  if [ -n "$t" ]; then printf '%s' "$t"; return 0; fi
  gcloud secrets versions access latest --secret="$GIT_SECRET" 2>/dev/null || true
}

# Clona <url> em <dir> se não existir; com PULL=1 atualiza (fast-forward) um clone existente.
git_sync() {
  local url="$1" dir="$2" tok
  local -a auth=()
  tok="$(git_token)"
  if [ -n "$tok" ]; then
    auth=(-c "http.extraheader=Authorization: Basic $(printf 'x-access-token:%s' "$tok" | base64 -w0)")
  fi
  if [ -d "$dir/.git" ]; then
    if [ "${PULL:-0}" = "1" ]; then git "${auth[@]}" -C "$dir" pull --ff-only; fi
  else
    mkdir -p "$(dirname "$dir")"
    git "${auth[@]}" clone "$url" "$dir"
  fi
}
