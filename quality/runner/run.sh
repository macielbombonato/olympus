#!/usr/bin/env bash
# Olympus quality runner: roda a bateria de qualidade e segurança (e os scripts de quality/) dentro de um container
# com todas as ferramentas. Único pré-requisito no hospedeiro: Docker com o plugin Compose v2 (Docker Desktop no macOS
# Intel/Apple Silicon, Docker Engine no Linux; Windows só via WSL2). Documentação: quality/runner/README.md
#
#   quality/runner/run.sh env-init          # cria os .env que faltam a partir dos .example (nunca sobrescreve)
#   quality/runner/run.sh build             # constrói a imagem com as versões de quality/versions.env
#   quality/runner/run.sh all               # stack + SonarQube + bateria completa -> relatório HTML
#   quality/runner/run.sh battery --label v2 --compare v1
#   quality/runner/run.sh help              # todos os subcomandos
#
# Variáveis: QUALITY_RUNNER_USER=auto|host|root, QUALITY_RUNNER_MODULES=caminho1,caminho2|none,
#            QUALITY_RUNNER_STACK_TIMEOUT=600, DOCKER_SOCK=/var/run/docker.sock (caminho do socket visto pelo daemon).
# Saída: o código de saída do comando executado no runner; 2 = erro de pré-requisito/configuração.
set -euo pipefail

RUNNER_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
REPO_ROOT="$(cd "$RUNNER_DIR/../.." && pwd -P)"
STATE_DIR="$REPO_ROOT/.tmp/quality-runner"
IMAGE=olympus/quality-runner:local
SERVICE=quality-runner
NODE_MODULES_VOLUME=olympus-quality-runner-frontend-node-modules
RUNNER_VOLUMES="olympus-quality-runner-frontend-node-modules olympus-quality-runner-home olympus-quality-runner-m2
olympus-quality-runner-npm olympus-quality-runner-tools-home olympus-quality-runner-osv-db
olympus-quality-runner-nuclei-templates"
BUILD_ARG_NAMES="QUALITY_RUNNER_BASE_IMAGE MAVEN_IMAGE DOCKER_CLI_IMAGE HADOLINT_IMAGE SHELLCHECK_IMAGE KUBE_LINTER_IMAGE
SYFT_IMAGE GITLEAKS_VERSION NUCLEI_VERSION OSV_SCANNER_VERSION KUBECTL_VERSION SEMGREP_VERSION SEMGREP_RULES_REF
SEMGREP_RULES_SHA256 NIKTO_VERSION NIKTO_ARCHIVE_SHA256"
export REPO_ROOT

if [ -t 2 ] && [ -z "${NO_COLOR:-}" ]; then
  C_RED=$'\033[31m'; C_YELLOW=$'\033[33m'; C_BLUE=$'\033[34m'; C_BOLD=$'\033[1m'; C_OFF=$'\033[0m'
else
  C_RED=''; C_YELLOW=''; C_BLUE=''; C_BOLD=''; C_OFF=''
fi
step() { printf '\n%s==> %s%s\n' "$C_BOLD$C_BLUE" "$*" "$C_OFF" >&2; }
info() { printf '    %s\n' "$*" >&2; }
warn() { printf '%sAVISO%s %s\n' "$C_YELLOW" "$C_OFF" "$*" >&2; }
err()  { printf '%sERRO%s %s\n' "$C_RED" "$C_OFF" "$*" >&2; }
die()  { err "$*"; exit 2; }
have() { command -v "$1" >/dev/null 2>&1; }

usage() {
  cat <<'EOF'
Uso: quality/runner/run.sh <subcomando> [argumentos]

  env-init            cria .env, quality/sonarqube/.env e quality/security/runtime/.env a partir dos .example
                      (só os que faltam; nunca sobrescreve)
  build [--no-cache]  constrói a imagem olympus/quality-runner:local (feito automaticamente na 1ª execução)
  all [args]          sobe a stack raiz e o SonarQube (+ bootstrap), espera a saúde e roda a bateria completa;
                      args vão para quality/battery/run.mjs (ex.: --label v2 --compare v1)
  battery [args]      só a bateria: node quality/battery/run.mjs [args] (--only, --skip-runtime, --modules ...)
  verify [args]       scripts/verify.sh (mvn verify + frontend + checks build-time rápidos)
  security [args]     quality/security/build-time.sh [args] (ex.: --heavy, --only semgrep,iac)
  runtime [args]      quality/security/runtime/run.sh [args] (stack precisa estar no ar; ex.: --full)
  sonar [args]        sobe + bootstrap do SonarQube e roda quality/sonarqube/analyze.sh [args]
  lint-shell          scripts/lint-shell.sh (ShellCheck + bash -n)
  stack-up            docker compose up -d --build da stack raiz e espera frontend/gateway responderem
  stack-down          docker compose down da stack raiz (mantém os volumes de dados)
  shell               bash interativo no runner (repositório no mesmo caminho do hospedeiro)
  exec <cmd...>       executa um comando qualquer no runner
  config [--compose]  mostra a configuração resolvida (identidade, socket, URLs, módulos, arquivos compose)
  clean [--image]     remove os caches do runner (.tmp/quality-runner e volumes olympus-quality-runner-*);
                      --image remove também a imagem. Não toca na stack, no SonarQube nem nos relatórios.
  help                esta ajuda

Relatórios: quality/reports/ (bateria: quality/reports/battery/olympus-quality-security-report-<label>.html).
Detalhes, riscos (docker.sock) e limitações: quality/runner/README.md
EOF
}

# ---------------------------------------------------------------- utilitários -----------------------------------
# dotenv_get <arquivo> <CHAVE>: valor da última ocorrência (sem interpretar o arquivo; só chaves não secretas).
dotenv_get() {
  [ -f "$1" ] || return 0
  sed -nE "s/^[[:space:]]*$2[[:space:]]*=[[:space:]]*//p" "$1" | tail -n 1 \
    | sed -E "s/[[:space:]]+#.*$//; s/^[\"']//; s/[\"'][[:space:]]*$//"
}

# image_tag <imagem>: tag sem o prefixo "v" (registry:porta/nome:v1.2.3@sha256:... -> 1.2.3).
image_tag() {
  local ref=${1%%@*}
  ref=${ref##*/}
  case "$ref" in *:*) ref=${ref##*:} ;; *) ref="" ;; esac
  printf '%s' "${ref#v}"
}

sha256_of() { # sha256_of <arquivo> (macOS: shasum; Linux: sha256sum)
  if have sha256sum; then sha256sum "$1" | awk '{ print $1 }'; else shasum -a 256 "$1" | awk '{ print $1 }'; fi
}

# ---------------------------------------------------------------- dentro do runner --------------------------------
in_runner() { [ "${OLYMPUS_QUALITY_RUNNER:-0}" = 1 ]; }

prepare_frontend() { # node_modules do Linux no volume nomeado: npm ci só quando o package-lock.json muda
  local dir="$REPO_ROOT/frontend" marker want current=""
  marker="$dir/node_modules/.olympus-runner-lock.sha256"
  [ -f "$dir/package-lock.json" ] || return 0
  want=$(sha256_of "$dir/package-lock.json")
  if [ -f "$marker" ]; then current=$(cat "$marker"); fi
  if [ "$want" = "$current" ] && [ -d "$dir/node_modules/.bin" ]; then
    return 0
  fi
  step "frontend: npm ci (node_modules do runner, volume $NODE_MODULES_VOLUME)"
  (cd "$dir" && npm ci --no-audit --no-fund)
  printf '%s\n' "$want" >"$marker"
}

wait_stack() {
  local timeout=${QUALITY_RUNNER_STACK_TIMEOUT:-600} deadline
  deadline=$(( $(date +%s) + timeout ))
  step "Aguardando a stack: $FRONTEND_URL/healthz e $GATEWAY_URL/actuator/health (timeout ${timeout}s)"
  until curl -fsS --noproxy '*' -m 5 -o /dev/null "$FRONTEND_URL/healthz" 2>/dev/null \
     && curl -fsS --noproxy '*' -m 5 -o /dev/null "$GATEWAY_URL/actuator/health" 2>/dev/null; do
    [ "$(date +%s)" -lt "$deadline" ] || die "a stack não respondeu em ${timeout}s — veja: docker compose logs (na raiz do repositório)"
    sleep 5
  done
  info "stack no ar"
}

root_compose() { docker compose --project-directory "$REPO_ROOT" -f "$REPO_ROOT/docker-compose.yml" "$@"; }
sonar_compose() {
  docker compose --project-directory "$REPO_ROOT/quality/sonarqube" -f "$REPO_ROOT/quality/sonarqube/docker-compose.yml" "$@"
}

internal() { # subcomandos usados pelo próprio wrapper, executados dentro do container
  in_runner || die "subcomando interno '$1': use quality/runner/run.sh help"
  cd "$REPO_ROOT"
  local cmd=$1; shift
  case "$cmd" in
    __battery) prepare_frontend; exec node quality/battery/run.mjs "$@" ;;
    __verify) prepare_frontend; exec scripts/verify.sh "$@" ;;
    __sonar-analyze) prepare_frontend; exec quality/sonarqube/analyze.sh "$@" ;;
    __stack-up)
      step "Stack raiz: docker compose up -d --build (via socket do hospedeiro)"
      root_compose up -d --build
      wait_stack ;;
    __stack-down) root_compose down ;;
    __wait-stack) wait_stack ;;
    __sonar-up)
      step "SonarQube: docker compose up -d (quality/sonarqube)"
      sonar_compose up -d ;;
    __prepare-identity) # como root: o volume do node_modules nasce root:root 0755; imprime o GID do socket
      mkdir -p frontend/node_modules
      chmod 1777 frontend/node_modules
      stat -c %g /var/run/docker.sock ;;
    __probe) # a identidade atual usa o socket e grava no repositório e no volume do node_modules?
      docker version >/dev/null 2>&1
      touch "$STATE_DIR/.probe"
      rm -f "$STATE_DIR/.probe"
      test -w frontend/node_modules ;;
    *) die "subcomando interno desconhecido: $cmd" ;;
  esac
}

# ---------------------------------------------------------------- hospedeiro --------------------------------------
check_docker() {
  have docker || die "Docker não encontrado. Instale o Docker Desktop (macOS/Windows+WSL2) ou o Docker Engine (Linux)."
  docker compose version >/dev/null 2>&1 \
    || die "plugin 'docker compose' (Compose v2) não encontrado — atualize o Docker Desktop ou instale docker-compose-plugin."
  docker info >/dev/null 2>&1 || die "daemon do Docker inacessível. O Docker Desktop está aberto? No Linux, seu usuário \
está no grupo docker (ou use Docker rootless)? Se um EDR (ex.: CrowdStrike) bloqueia o socket, o runner não funciona \
nesta máquina — não tente contornar."
  case "${DOCKER_HOST:-}" in
    tcp://*|ssh://*) warn "DOCKER_HOST=$DOCKER_HOST é remoto: os bind mounts do repositório precisam existir no MESMO caminho \
na máquina do daemon — o runner só é suportado com o daemon local." ;;
  esac
}

load_versions() {
  set -a
  # shellcheck source=../versions.env
  . "$REPO_ROOT/quality/versions.env"
  set +a
  GITLEAKS_VERSION=${GITLEAKS_VERSION:-$(image_tag "$GITLEAKS_IMAGE")}
  NUCLEI_VERSION=${NUCLEI_VERSION:-$(image_tag "$NUCLEI_IMAGE")}
  SEMGREP_VERSION=${SEMGREP_VERSION:-$(image_tag "$SEMGREP_IMAGE")}
  NIKTO_VERSION=${NIKTO_VERSION:-$(image_tag "$NIKTO_IMAGE")}
  export GITLEAKS_VERSION NUCLEI_VERSION SEMGREP_VERSION NIKTO_VERSION
  local name value
  for name in $BUILD_ARG_NAMES; do
    value=${!name:-}
    case "$value" in
      '') die "quality/versions.env: $name está vazio" ;;
      latest|*:latest) die "quality/versions.env: $name=$value — fixe uma versão (nunca latest)" ;;
    esac
  done
}

check_dockerfile_defaults() { # avisa quando o default de um ARG do Dockerfile diverge de quality/versions.env
  local name def drift=0
  for name in $BUILD_ARG_NAMES; do
    def=$(awk -v n="$name" 'index($0, "ARG " n "=") == 1 { sub(/^[^=]*=/, ""); print; exit }' "$RUNNER_DIR/Dockerfile")
    if [ -n "$def" ] && [ "$def" != "${!name}" ]; then
      warn "Dockerfile: ARG $name=$def, mas quality/versions.env usa ${!name} (o build usa versions.env; alinhe o default)"
      drift=1
    fi
  done
  return "$drift"
}

detect_docker_sock() {
  if [ -n "${DOCKER_SOCK:-}" ]; then
    :
  elif [ "$(uname -s)" = Linux ]; then
    # Linux (inclui Docker rootless): o caminho do socket do contexto atual é o mesmo visto pelo daemon.
    local endpoint
    endpoint=$(docker context inspect --format '{{.Endpoints.docker.Host}}' 2>/dev/null || true)
    case "${DOCKER_HOST:-$endpoint}" in
      unix://*) DOCKER_SOCK=${DOCKER_HOST:-$endpoint}; DOCKER_SOCK=${DOCKER_SOCK#unix://} ;;
      *) DOCKER_SOCK=/var/run/docker.sock ;;
    esac
  else
    # Docker Desktop/Colima: /var/run/docker.sock é o caminho dentro da VM do daemon (o ~/.docker/run/docker.sock do
    # macOS não é montável como bind source).
    DOCKER_SOCK=/var/run/docker.sock
  fi
  export DOCKER_SOCK
}

resolve_ports_and_urls() {
  OLYMPUS_HTTP_PORT=${OLYMPUS_HTTP_PORT:-$(dotenv_get "$REPO_ROOT/.env" OLYMPUS_HTTP_PORT)}
  OLYMPUS_GATEWAY_PORT=${OLYMPUS_GATEWAY_PORT:-$(dotenv_get "$REPO_ROOT/.env" OLYMPUS_GATEWAY_PORT)}
  POSTGRES_HOST_PORT=${POSTGRES_HOST_PORT:-$(dotenv_get "$REPO_ROOT/.env" POSTGRES_HOST_PORT)}
  SONAR_HOST_PORT=${SONAR_HOST_PORT:-$(dotenv_get "$REPO_ROOT/quality/sonarqube/.env" SONAR_HOST_PORT)}
  OLYMPUS_HTTP_PORT=${OLYMPUS_HTTP_PORT:-3000}
  OLYMPUS_GATEWAY_PORT=${OLYMPUS_GATEWAY_PORT:-8088}
  POSTGRES_HOST_PORT=${POSTGRES_HOST_PORT:-5434}
  SONAR_HOST_PORT=${SONAR_HOST_PORT:-9000}
  # Fora da olympus-net de propósito: a stack é alcançada pelas portas publicadas no hospedeiro.
  RUNNER_FRONTEND_URL=${QUALITY_RUNNER_FRONTEND_URL:-http://host.docker.internal:$OLYMPUS_HTTP_PORT}
  RUNNER_GATEWAY_URL=${QUALITY_RUNNER_GATEWAY_URL:-http://host.docker.internal:$OLYMPUS_GATEWAY_PORT}
  export OLYMPUS_HTTP_PORT OLYMPUS_GATEWAY_PORT POSTGRES_HOST_PORT RUNNER_FRONTEND_URL RUNNER_GATEWAY_URL
  resolve_sonar
}

resolve_sonar() {
  # Com a rede olympus-sonar existente o runner entra nela (o SonarQube publica só em 127.0.0.1 do hospedeiro, que o
  # host-gateway do Linux não alcança); senão usa a porta publicada via host.docker.internal (Docker Desktop).
  if docker network inspect olympus-sonar >/dev/null 2>&1; then
    SONAR_NET=1
    RUNNER_SONAR_HOST_URL=http://sonarqube:9000
    RUNNER_SONAR_HOST_URL_DOCKER=http://sonarqube:9000
    RUNNER_SONAR_DOCKER_NETWORK=olympus-sonar
  else
    SONAR_NET=0
    RUNNER_SONAR_HOST_URL=http://host.docker.internal:$SONAR_HOST_PORT
    RUNNER_SONAR_HOST_URL_DOCKER=http://host.docker.internal:$SONAR_HOST_PORT
    RUNNER_SONAR_DOCKER_NETWORK=
  fi
  export RUNNER_SONAR_HOST_URL RUNNER_SONAR_HOST_URL_DOCKER RUNNER_SONAR_DOCKER_NETWORK
}

abs_dir() { # abs_dir <caminho relativo à raiz do repositório ou absoluto>
  (cd "$REPO_ROOT" && cd "$1" 2>/dev/null && pwd -P)
}

# Repositórios de módulos (../olympus-*) montados somente leitura no mesmo caminho — a bateria os copia para .tmp/.
write_modules_overlay() {
  local spec=${QUALITY_RUNNER_MODULES:-} file="$STATE_DIR/compose.modules.yml" paths="" p d
  MODULE_PATHS=""
  if [ "$spec" = none ]; then
    rm -f "$file"; return 0
  fi
  if [ -n "$spec" ]; then
    paths=$(printf '%s\n' "$spec" | tr ',' '\n')
  else
    for d in "$(dirname "$REPO_ROOT")"/olympus-*; do
      if [ -f "$d/docker-compose.yml" ]; then paths="$paths$d"$'\n'; fi
    done
  fi
  # --modules nome=caminho[,nome=caminho] (bateria) e BATTERY_MODULES também precisam estar montados.
  paths="$paths"$'\n'$(printf '%s\n' "${BATTERY_MODULES:-},${EXTRA_MODULES:-}" | tr ',' '\n' | sed -n 's/^[^=]*=//p')
  while IFS= read -r p; do
    [ -n "$p" ] || continue
    d=$(abs_dir "$p") || { warn "módulo ignorado (diretório não encontrado): $p"; continue; }
    case "$d" in *\"*|*\\*) warn "módulo ignorado (caminho com aspas/barra invertida): $d"; continue ;; esac
    case "$d" in "$REPO_ROOT"|"$REPO_ROOT"/*) continue ;; esac
    case $'\n'"$MODULE_PATHS" in *$'\n'"$d"$'\n'*) continue ;; esac
    MODULE_PATHS="$MODULE_PATHS$d"$'\n'
  done <<<"$paths"
  if [ -z "$MODULE_PATHS" ]; then
    rm -f "$file"; return 0
  fi
  {
    printf '# Gerado por quality/runner/run.sh (módulos montados somente leitura no mesmo caminho) — não edite.\n'
    printf 'services:\n  %s:\n    volumes:\n' "$SERVICE"
    while IFS= read -r d; do
      [ -n "$d" ] || continue
      printf '      - type: bind\n        source: "%s"\n        target: "%s"\n        read_only: true\n' "$d" "$d"
    done <<<"$MODULE_PATHS"
  } >"$file"
}

compose_files() { # monta COMPOSE_ARGS conforme identidade, rede do SonarQube, módulos e override local
  COMPOSE_ARGS=(-f "$RUNNER_DIR/docker-compose.yml")
  if [ "${SONAR_NET:-0}" = 1 ]; then COMPOSE_ARGS+=(-f "$RUNNER_DIR/docker-compose.sonar-net.yml"); fi
  if [ "${RUNNER_MODE:-host}" = root ]; then COMPOSE_ARGS+=(-f "$RUNNER_DIR/docker-compose.root.yml"); fi
  if [ -f "$STATE_DIR/compose.modules.yml" ]; then COMPOSE_ARGS+=(-f "$STATE_DIR/compose.modules.yml"); fi
  if [ -f "$RUNNER_DIR/docker-compose.local.yml" ]; then COMPOSE_ARGS+=(-f "$RUNNER_DIR/docker-compose.local.yml"); fi
}

compose() { compose_files; docker compose --project-directory "$RUNNER_DIR" "${COMPOSE_ARGS[@]}" "$@"; }

ensure_image() {
  docker image inspect "$IMAGE" >/dev/null 2>&1 && return 0
  step "Primeira execução: construindo $IMAGE (alguns minutos; depois fica em cache)"
  build_image
}

build_image() {
  check_dockerfile_defaults || true
  compose build "$@" "$SERVICE"
  rm -f "$STATE_DIR/identity"
}

# Identidade do container: UID/GID do hospedeiro + GID do socket (arquivos no repositório ficam com o seu usuário);
# fallback root só quando esse UID não consegue usar o socket ou gravar no repositório (Docker Desktop com socket
# root:root 0660 sem grupo, Docker rootless, Podman). Resultado em cache por contexto/UID/imagem/volume.
identity_key() { # identity_key <modo pedido>
  local context image_id volume_created
  context=$(docker context show 2>/dev/null || echo default)
  image_id=$(docker image inspect --format '{{.Id}}' "$IMAGE")
  volume_created=$(docker volume inspect --format '{{.CreatedAt}}' "$NODE_MODULES_VOLUME" 2>/dev/null || true)
  printf '%s' "$context|$(id -u):$(id -g)|$DOCKER_SOCK|$1|$image_id|$volume_created"
}

resolve_identity() {
  local wanted=${QUALITY_RUNNER_USER:-auto} key cached out gid
  case "$wanted" in auto|host|root) ;; *) die "QUALITY_RUNNER_USER deve ser auto|host|root (recebido: $wanted)" ;; esac
  key=$(identity_key "$wanted")
  cached=$(cat "$STATE_DIR/identity" 2>/dev/null || true)
  if [ -n "$cached" ] && [ "${cached%|*|*}" = "$key" ]; then
    DOCKER_SOCK_GID=${cached##*|}; RUNNER_MODE=${cached%|*}; RUNNER_MODE=${RUNNER_MODE##*|}
    apply_identity; return 0
  fi

  step "Detectando identidade do container (uma vez; fica em cache em .tmp/quality-runner/)"
  # Como root: prepara o volume do node_modules (nasce root:root 0755) e lê o GID do socket.
  RUNNER_MODE=root DOCKER_SOCK_GID=0; apply_identity
  out=$(compose run --rm --no-deps -T "$SERVICE" quality/runner/run.sh __prepare-identity) \
    || die "não foi possível iniciar o runner (veja a mensagem acima). DOCKER_SOCK=$DOCKER_SOCK está correto?"
  gid=$(printf '%s\n' "$out" | tr -d '\r' | tail -n 1)
  case "$gid" in ''|*[!0-9]*) die "GID do socket inesperado: '$gid'" ;; esac
  DOCKER_SOCK_GID=$gid

  RUNNER_MODE=$wanted
  if [ "$wanted" = auto ]; then
    RUNNER_MODE=host; apply_identity
    if probe_identity; then
      info "usuário do hospedeiro ($(id -u):$(id -g)) + grupo do socket ($DOCKER_SOCK_GID)"
    else
      RUNNER_MODE=root; apply_identity
      probe_identity || die "o runner não consegue usar o socket do Docker nem como root — veja quality/runner/README.md"
      warn "seu UID não acessa o socket/repositório dentro do container: usando root no container (docker-compose.root.yml)"
    fi
  fi
  apply_identity
  mkdir -p "$STATE_DIR"
  # Chave recalculada: o volume do node_modules pode ter acabado de ser criado pela preparação acima.
  printf '%s|%s|%s\n' "$(identity_key "$wanted")" "$RUNNER_MODE" "$DOCKER_SOCK_GID" >"$STATE_DIR/identity"
}

apply_identity() {
  if [ "$RUNNER_MODE" = root ]; then RUNNER_UID=0 RUNNER_GID=0; else RUNNER_UID=$(id -u) RUNNER_GID=$(id -g); fi
  export RUNNER_UID RUNNER_GID DOCKER_SOCK_GID
}

probe_identity() {
  compose run --rm --no-deps -T "$SERVICE" quality/runner/run.sh __probe >/dev/null 2>&1
}

check_env_files() { # check_env_files <subcomando>
  local f
  for f in .env quality/sonarqube/.env quality/security/runtime/.env; do
    [ -f "$REPO_ROOT/$f" ] && continue
    case "$1:$f" in
      all:quality/sonarqube/.env|sonar:quality/sonarqube/.env)
        die "$f não existe (o bootstrap do SonarQube precisa de SONAR_ADMIN_PASSWORD). Rode: quality/runner/run.sh env-init" ;;
      all:*|runtime:quality/security/runtime/.env|stack-up:.env)
        warn "$f não existe — usando os defaults de desenvolvimento. Para criar: quality/runner/run.sh env-init" ;;
    esac
  done
  return 0
}

check_linux_sonar() {
  [ "$(uname -s)" = Linux ] || return 0
  local v
  v=$(cat /proc/sys/vm/max_map_count 2>/dev/null || echo 0)
  [ "$v" -ge 262144 ] || warn "vm.max_map_count=$v (< 262144): o SonarQube (Elasticsearch) pode não subir. \
Ajuste: sudo sysctl -w vm.max_map_count=262144 (ou veja quality/sonarqube/.env.example)"
}

prepare_host() { # prepare_host <subcomando> [args...]
  local sub=$1; shift
  EXTRA_MODULES=$(arg_value --modules "" "$@")
  check_docker
  mkdir -p "$STATE_DIR/tmp"
  load_versions
  detect_docker_sock
  resolve_ports_and_urls
  check_env_files "$sub"
  write_modules_overlay
  RUNNER_MODE=host DOCKER_SOCK_GID=0
  apply_identity
  ensure_image
  resolve_identity
}

arg_value() { # arg_value <--opção> <default> [args...]: valor de "--opção valor" nos argumentos
  local name=$1 value=$2; shift 2
  while [ $# -gt 0 ]; do
    if [ "$1" = "$name" ] && [ $# -gt 1 ]; then value=$2; fi
    shift
  done
  printf '%s' "$value"
}

runner() { # runner <comando...>: um container descartável do runner
  local tty=()
  { [ -t 0 ] && [ -t 1 ]; } || tty=(-T)
  compose run --rm --no-deps ${tty[@]+"${tty[@]}"} "$SERVICE" "$@"
}

sonar_up() {
  check_linux_sonar
  runner quality/runner/run.sh __sonar-up
  resolve_sonar
  step "SonarQube: bootstrap (senha do admin, projetos, token, quality gate)"
  runner quality/sonarqube/bootstrap.sh
}

print_report() { # print_report <rc> <args da bateria...>
  local rc=$1 html; shift
  html="$REPO_ROOT/quality/reports/battery/olympus-quality-security-report-$(arg_value --label v1 "$@").html"
  if [ -f "$html" ]; then
    step "Relatório da bateria"
    info "$html"
    if [ "$(uname -s)" = Darwin ]; then info "abrir: open \"$html\""; fi
  else
    warn "relatório HTML não encontrado em $html (veja a saída acima)"
  fi
  return "$rc"
}

env_init() {
  local f created=0
  for f in .env quality/sonarqube/.env quality/security/runtime/.env; do
    if [ -f "$REPO_ROOT/$f" ]; then
      info "mantido (já existe): $f"
    elif [ -f "$REPO_ROOT/$f.example" ]; then
      cp "$REPO_ROOT/$f.example" "$REPO_ROOT/$f"
      info "criado: $f (a partir de $f.example)"
      created=1
    else
      warn "sem modelo: $f.example"
    fi
  done
  [ "$created" = 0 ] || warn "os .example trazem senhas de DESENVOLVIMENTO públicas — troque-as fora da sua máquina local."
}

show_config() {
  step "Quality runner — configuração resolvida"
  info "repositório:      $REPO_ROOT (montado no mesmo caminho)"
  info "imagem:           $IMAGE ($(docker image inspect --format '{{.Id}}' "$IMAGE" 2>/dev/null | cut -c1-19))"
  info "identidade:       $RUNNER_MODE (uid:gid $RUNNER_UID:$RUNNER_GID, grupo do socket $DOCKER_SOCK_GID)"
  info "socket:           $DOCKER_SOCK -> /var/run/docker.sock"
  info "stack:            $RUNNER_FRONTEND_URL  $RUNNER_GATEWAY_URL"
  info "SonarQube:        $RUNNER_SONAR_HOST_URL${RUNNER_SONAR_DOCKER_NETWORK:+ (rede $RUNNER_SONAR_DOCKER_NETWORK)}"
  info "módulos (ro):     $(printf '%s' "${MODULE_PATHS:-nenhum}" | tr '\n' ' ')"
  compose_files
  info "arquivos compose: ${COMPOSE_ARGS[*]}"
  if [ "${1:-}" = --compose ]; then
    # Segredos repassados do seu ambiente nunca são impressos.
    env -u NVD_API_KEY -u SONAR_TOKEN -u OLYMPUS_SCAN_USER -u OLYMPUS_SCAN_PASSWORD \
      docker compose --project-directory "$RUNNER_DIR" "${COMPOSE_ARGS[@]}" config
  fi
}

clean() {
  local v
  step "Removendo caches do quality runner"
  rm -rf "$STATE_DIR"
  info "removido: .tmp/quality-runner/"
  for v in $RUNNER_VOLUMES; do
    if docker volume rm "$v" >/dev/null 2>&1; then info "volume removido: $v"; fi
  done
  if [ "${1:-}" = --image ] && docker image rm "$IMAGE" >/dev/null 2>&1; then
    info "imagem removida: $IMAGE"
  fi
  # Ponto de montagem vazio que o Docker cria no hospedeiro quando não havia frontend/node_modules.
  if rmdir "$REPO_ROOT/frontend/node_modules" 2>/dev/null; then info "removido: frontend/node_modules (vazio)"; fi
}

main() {
  local sub=${1:-help} rc=0
  if [ $# -gt 0 ]; then shift; fi
  case "$sub" in
    __*) internal "$sub" "$@" ;;
    help|-h|--help) usage ;;
    env-init) env_init ;;
    clean) check_docker; clean "$@" ;;
    build)
      check_docker; mkdir -p "$STATE_DIR/tmp"; load_versions; detect_docker_sock; resolve_ports_and_urls
      write_modules_overlay; RUNNER_MODE=host DOCKER_SOCK_GID=0; apply_identity
      step "Construindo $IMAGE (versões de quality/versions.env)"
      build_image "$@" ;;
    config) prepare_host "$sub"; show_config "$@" ;;
    shell) prepare_host "$sub"; runner bash ;;
    exec) [ $# -gt 0 ] || die "uso: quality/runner/run.sh exec <comando...>"; prepare_host "$sub" "$@"; runner "$@" ;;
    battery)
      prepare_host "$sub" "$@"
      runner quality/runner/run.sh __battery "$@" || rc=$?
      print_report "$rc" "$@" ;;
    verify) prepare_host "$sub"; runner quality/runner/run.sh __verify "$@" ;;
    security) prepare_host "$sub"; runner quality/security/build-time.sh "$@" ;;
    runtime) prepare_host "$sub"; runner quality/security/runtime/run.sh "$@" ;;
    lint-shell) prepare_host "$sub"; runner scripts/lint-shell.sh "$@" ;;
    stack-up) prepare_host "$sub"; runner quality/runner/run.sh __stack-up ;;
    stack-down) prepare_host "$sub"; runner quality/runner/run.sh __stack-down ;;
    sonar) prepare_host "$sub"; sonar_up; runner quality/runner/run.sh __sonar-analyze "$@" ;;
    all)
      prepare_host "$sub" "$@"
      runner quality/runner/run.sh __stack-up
      sonar_up
      step "Bateria completa (quality/battery/run.mjs $*)"
      runner quality/runner/run.sh __battery "$@" || rc=$?
      print_report "$rc" "$@" ;;
    *) err "subcomando desconhecido: $sub"; usage >&2; exit 2 ;;
  esac
}

main "$@"
