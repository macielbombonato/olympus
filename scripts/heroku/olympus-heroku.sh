#!/usr/bin/env bash
# Olympus no Heroku (docs/deploy-heroku.md): 5 apps com stack "container", Heroku Postgres para auth/registry/core,
# config vars (segredos gerados com openssl, nunca impressos) e publicação das imagens no Container Registry.
#
#   scripts/heroku/olympus-heroku.sh create            # apps + stack container + Heroku Postgres (idempotente)
#   scripts/heroku/olympus-heroku.sh config            # config vars de todos os apps (reaproveita segredos existentes)
#   scripts/heroku/olympus-heroku.sh deploy [svc...]   # build linux/amd64 + push + release (padrão: todos, em ordem)
#   scripts/heroku/olympus-heroku.sh status            # dynos e health de cada app
#   scripts/heroku/olympus-heroku.sh all               # create + config + deploy
#   svc = auth | registry | core | gateway | web
#
# Configuração: variáveis abaixo, sobrescritas por deploy/heroku/heroku.env (gitignored; modelo heroku.env.example).
# Requisitos: heroku CLI logada (heroku login), docker com BuildKit, openssl, curl.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
SETTINGS="${HEROKU_SETTINGS:-$ROOT/deploy/heroku/heroku.env}"
if [ -f "$SETTINGS" ]; then
  # shellcheck disable=SC1090 # arquivo local do usuário
  . "$SETTINGS"
fi

# ---------- variáveis ----------
HEROKU_TEAM="${HEROKU_TEAM:-}"                 # vazio = conta pessoal
APP_PREFIX="${APP_PREFIX:-}"                   # obrigatório; nomes de app são globais no Heroku
REGION="${REGION:-us}"                         # us | eu
PG_PLAN="${PG_PLAN:-essential-0}"
DYNO_JAVA="${DYNO_JAVA:-standard-1x}"          # auth, registry, gateway
DYNO_CORE="${DYNO_CORE:-standard-2x}"
DYNO_WEB="${DYNO_WEB:-basic}"
PUBLIC_URL="${PUBLIC_URL:-}"                   # vazio = URL *.herokuapp.com do app web
ROOT_EMAIL="${ROOT_EMAIL:-admin@exemplo.com}"
HIKARI_POOL="${HIKARI_POOL:-5}"
SECRETS_FILE="${SECRETS_FILE:-$ROOT/deploy/heroku/secrets.local.env}"
ALL_SERVICES=(auth registry core gateway web)
# --------------------------------

log() { printf '\033[1;34m==>\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[aviso]\033[0m %s\n' "$*" >&2; }
die() { printf '\033[1;31m[erro]\033[0m %s\n' "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null || die "comando '$1' não encontrado (veja docs/deploy-heroku.md, seção 8.2)."; }

check_prefix() {
  [[ "$APP_PREFIX" =~ ^[a-z][a-z0-9-]{1,20}$ ]] \
    || die "defina APP_PREFIX (minúsculas/dígitos/hífen, até 21 caracteres) em $SETTINGS ou no ambiente."
}

app_of() { printf '%s-%s' "$APP_PREFIX" "$1"; }

module_of() {
  case "$1" in
    auth) echo auth-service ;;
    registry) echo registry-service ;;
    core) echo core-service ;;
    gateway) echo gateway ;;
    web) echo frontend ;;
    *) die "serviço desconhecido: $1 (use: ${ALL_SERVICES[*]})" ;;
  esac
}

dyno_of() {
  case "$1" in
    core) echo "$DYNO_CORE" ;;
    web) echo "$DYNO_WEB" ;;
    auth | registry | gateway) echo "$DYNO_JAVA" ;;
    *) die "serviço desconhecido: $1" ;;
  esac
}

# Flags da JVM pelo tamanho do dyno: o limite de memória do dyno pode não ser visível para a JVM, então -Xmx é explícito.
java_opts() {
  case "$1" in
    standard-2x)
      echo "-Xmx600m -Xss512k -XX:MaxMetaspaceSize=192m -XX:ReservedCodeCacheSize=96m -XX:MaxDirectMemorySize=96m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError" ;;
    performance-*)
      echo "-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError" ;;
    *)
      echo "-Xmx256m -Xss512k -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=64m -XX:MaxDirectMemorySize=64m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError" ;;
  esac
}

# URL https real do app (o Heroku acrescenta um sufixo aleatório ao nome), sem barra final.
web_url() {
  local url
  url="$(heroku apps:info --shell -a "$(app_of "$1")" | sed -n 's/^web_url=//p')"
  [ -n "$url" ] || die "não consegui ler a web_url de $(app_of "$1") (o app existe? rode 'create')."
  printf '%s' "${url%/}"
}

cmd_create() {
  local s a team=()
  [ -z "$HEROKU_TEAM" ] || team=(--team "$HEROKU_TEAM")
  for s in "${ALL_SERVICES[@]}"; do
    a="$(app_of "$s")"
    if heroku apps:info -a "$a" >/dev/null 2>&1; then
      log "app $a já existe"
    else
      log "criando app $a (região $REGION, stack container)"
      heroku apps:create "$a" --stack container --region "$REGION" "${team[@]}" >/dev/null
    fi
    heroku stack:set container -a "$a" >/dev/null
  done
  for s in auth registry core; do
    a="$(app_of "$s")"
    if [ -n "$(heroku config:get DATABASE_URL -a "$a")" ]; then
      log "Heroku Postgres de $a já existe"
    else
      log "criando heroku-postgresql:$PG_PLAN em $a (pode levar alguns minutos)"
      heroku addons:create "heroku-postgresql:$PG_PLAN" -a "$a" --wait >/dev/null
    fi
  done
}

# Segredos: arquivo local (0600) > valores já configurados no Heroku > gerados agora. Nunca são impressos.
load_secrets() {
  if [ -f "$SECRETS_FILE" ]; then
    # shellcheck disable=SC1090 # arquivo local gerado por este script
    . "$SECRETS_FILE"
  fi
  local auth core
  auth="$(app_of auth)"
  core="$(app_of core)"
  INTERNAL_KEY="${INTERNAL_KEY:-$(heroku config:get OLYMPUS_INTERNAL_KEY -a "$core")}"
  ENCRYPTION_KEY="${ENCRYPTION_KEY:-$(heroku config:get OLYMPUS_ENCRYPTION_KEY -a "$auth")}"
  ROOT_PASSWORD="${ROOT_PASSWORD:-$(heroku config:get OLYMPUS_ROOT_PASSWORD -a "$auth")}"
  JWT_PRIVATE_KEY="${JWT_PRIVATE_KEY:-$(heroku config:get OLYMPUS_JWT_PRIVATE_KEY -a "$auth")}"
  INTERNAL_KEY="${INTERNAL_KEY:-$(openssl rand -hex 32)}"
  ENCRYPTION_KEY="${ENCRYPTION_KEY:-$(openssl rand -base64 32)}"
  ROOT_PASSWORD="${ROOT_PASSWORD:-Oly-$(openssl rand -hex 10)}"
  if [ -z "$JWT_PRIVATE_KEY" ]; then
    JWT_PRIVATE_KEY="$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null)"
  fi
  if [ ! -f "$SECRETS_FILE" ]; then
    mkdir -p "$(dirname "$SECRETS_FILE")"
    (
      umask 077
      {
        echo "# Segredos do Olympus no Heroku — NÃO versionar (gitignored). Guarde uma cópia num cofre."
        printf 'INTERNAL_KEY=%q\n' "$INTERNAL_KEY"
        printf 'ENCRYPTION_KEY=%q\n' "$ENCRYPTION_KEY"
        printf 'ROOT_PASSWORD=%q\n' "$ROOT_PASSWORD"
        printf 'JWT_PRIVATE_KEY=%q\n' "$JWT_PRIVATE_KEY"
      } >"$SECRETS_FILE"
    )
    log "segredos gravados em ${SECRETS_FILE#"$ROOT"/} (0600, gitignored). A senha do rootuser está lá (ROOT_PASSWORD)."
  fi
}

# heroku config:set ecoa os valores: a saída padrão é descartada para nenhum segredo aparecer no terminal.
set_config() {
  local app="$1"
  shift
  log "config vars de $app (${#} variáveis)"
  heroku config:set -a "$app" "$@" >/dev/null
}

cmd_config() {
  load_secrets
  local auth registry core gateway web public
  auth="$(web_url auth)"
  registry="$(web_url registry)"
  core="$(web_url core)"
  gateway="$(web_url gateway)"
  web="$(web_url web)"
  public="${PUBLIC_URL:-$web}"
  local common=(SPRING_PROFILES_ACTIVE=prod OLYMPUS_ISSUER=olympus "OLYMPUS_INTERNAL_KEY=$INTERNAL_KEY")
  local db=("SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=$HIKARI_POOL" SERVER_TOMCAT_THREADS_MAX=50)
  local jwks="OLYMPUS_JWKS_URI=$auth/.well-known/jwks.json"
  local cors="$public"
  [ "$public" = "$web" ] || cors="$public,$web"

  set_config "$(app_of auth)" "${common[@]}" "${db[@]}" "JAVA_TOOL_OPTIONS=$(java_opts "$(dyno_of auth)")" \
    "OLYMPUS_CORE_URL=$core" "OLYMPUS_PUBLIC_URL=$public" "OLYMPUS_ROOT_EMAIL=$ROOT_EMAIL" \
    "OLYMPUS_ROOT_PASSWORD=$ROOT_PASSWORD" "OLYMPUS_ENCRYPTION_KEY=$ENCRYPTION_KEY" \
    "OLYMPUS_JWT_PRIVATE_KEY=$JWT_PRIVATE_KEY"
  set_config "$(app_of registry)" "${common[@]}" "${db[@]}" "JAVA_TOOL_OPTIONS=$(java_opts "$(dyno_of registry)")" \
    "$jwks" "OLYMPUS_CORE_URL=$core"
  set_config "$(app_of core)" "${common[@]}" "${db[@]}" "JAVA_TOOL_OPTIONS=$(java_opts "$(dyno_of core)")" \
    "$jwks" "OLYMPUS_AUTH_URL=$auth" "OLYMPUS_REGISTRY_URL=$registry" "OLYMPUS_GATEWAY_URL=$gateway" \
    OLYMPUS_FILES_DIR=/tmp/olympus/files OLYMPUS_BACKUPS_DIR=/tmp/olympus/backups
  set_config "$(app_of gateway)" "${common[@]}" "JAVA_TOOL_OPTIONS=$(java_opts "$(dyno_of gateway)")" \
    "$jwks" "OLYMPUS_AUTH_URL=$auth" "OLYMPUS_REGISTRY_URL=$registry" "OLYMPUS_CORE_URL=$core" \
    "OLYMPUS_CORS_ORIGINS=$cors"
  set_config "$(app_of web)" "GATEWAY_URL=$gateway" "GATEWAY_HOST_HEADER=${gateway#https://}"
  log "URL pública: $public"
}

cmd_deploy() {
  local services=("$@") s a img
  [ "${#services[@]}" -gt 0 ] || services=("${ALL_SERVICES[@]}")
  heroku container:login >/dev/null
  for s in "${services[@]}"; do
    a="$(app_of "$s")"
    img="registry.heroku.com/$a/web"
    log "build $s ($(module_of "$s")) → $img"
    if [ "$s" = web ]; then
      docker build --platform linux/amd64 --provenance=false -t "$img" "$ROOT/frontend"
    else
      docker build --platform linux/amd64 --provenance=false -f "$ROOT/docker/service.Dockerfile" \
        --build-arg "SERVICE=$(module_of "$s")" -t "$img" "$ROOT"
    fi
    docker push "$img"
    heroku container:release web -a "$a"
    heroku ps:type "web=$(dyno_of "$s")" -a "$a" >/dev/null
    log "$s publicado. Logs: heroku logs --tail -a $a"
  done
}

cmd_status() {
  local s a url path
  for s in "${ALL_SERVICES[@]}"; do
    a="$(app_of "$s")"
    heroku ps -a "$a" || true
    url="$(web_url "$s")"
    path=/actuator/health/readiness
    [ "$s" != web ] || path=/healthz
    if curl -fsS -m 15 -o /dev/null "$url$path"; then log "$s OK ($url$path)"; else warn "$s sem resposta OK em $url$path"; fi
  done
}

main() {
  local cmd="${1:-}"
  [ "$#" -eq 0 ] || shift
  need heroku
  check_prefix
  case "$cmd" in
    create) cmd_create ;;
    config) need openssl; cmd_config ;;
    deploy) need docker; cmd_deploy "$@" ;;
    status) need curl; cmd_status ;;
    all) need openssl; need docker; cmd_create; cmd_config; cmd_deploy ;;
    *) die "uso: $0 create | config | deploy [${ALL_SERVICES[*]}] | status | all" ;;
  esac
}

main "$@"
