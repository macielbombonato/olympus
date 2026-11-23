#!/usr/bin/env bash
# Smoke de ponta a ponta do backup/restauração do Olympus contra a stack em execução (Docker Compose ou k8s).
#
#   BASE_URL=http://localhost:3000 ./scripts/backup-smoke.sh        # via nginx do frontend (padrão)
#   BASE_URL=http://localhost:8088 ./scripts/backup-smoke.sh        # direto no gateway
#
# Fluxo: login -> contagens de referência -> backup COM SENHA -> download por ticket -> cria dados extras
#        (grupo + campo customizado) -> upload do arquivo -> restore dry-run -> restore real -> novo login ->
#        contagens iguais e dados extras removidos -> segundo restore (idempotência) -> contagens iguais.
#
# ATENÇÃO: o restore SUBSTITUI os dados da plataforma (auth, registry e core). Rode apenas em ambientes de
# desenvolvimento/teste. Sem a confirmação explícita abaixo o script não executa o restore:
#   BACKUP_SMOKE_CONFIRM=yes ./scripts/backup-smoke.sh
#
# Variáveis (todas opcionais):
#   BASE_URL                  http://localhost:3000   origem (nginx do frontend ou gateway :8088); caminhos /api/...
#   ROOT_USER                 rootuser
#   ROOT_PASSWORD             senha do rootuser; senão OLYMPUS_ROOT_PASSWORD; senão o default de DEV Olympus#Dev2026
#   BACKUP_PASSWORD           senha de criptografia do backup (padrão: gerada aleatoriamente, nunca impressa)
#   JOB_TIMEOUT               segundos de espera por job de backup/restore (padrão 1800)
#   HTTP_TIMEOUT              segundos para chamadas de upload/download (padrão 3600)
#   SMOKE_NO_PYTHON=1         força o parsing JSON via grep/sed mesmo com python3 instalado
#   BACKUP_SMOKE_KEEP=1       mantém o arquivo de backup baixado em ./backups/ (ignorado pelo git)
#
# Requisitos: bash (compatível com o 3.2 do macOS) e curl. JSON: usa python3 se existir; sem python3 cai
# para parsing simples com grep/sed (suficiente para os campos usados aqui: id, status, backupId, url,
# totalElements, accessToken). Nunca imprime senhas nem tokens.
set -euo pipefail

BASE_URL=${BASE_URL:-http://localhost:3000}
BASE_URL=${BASE_URL%/}
ROOT_USER=${ROOT_USER:-rootuser}
ROOT_PASSWORD=${ROOT_PASSWORD:-${OLYMPUS_ROOT_PASSWORD:-Olympus#Dev2026}}
JOB_TIMEOUT=${JOB_TIMEOUT:-1800}
HTTP_TIMEOUT=${HTTP_TIMEOUT:-3600}
TS=$(date +%s)
BACKUP_PASSWORD=${BACKUP_PASSWORD:-"smoke-${TS}-${RANDOM}${RANDOM}-Aa1"}

ROOT_DIR=$(cd "$(dirname "$0")/.." && pwd)
WORK=$(mktemp -d "${TMPDIR:-/tmp}/olympus-backup-smoke.XXXXXX")
trap 'rm -rf "$WORK"' EXIT
BODY="$WORK/body.json"
ARCHIVE="$WORK/smoke-backup-$TS.zip.enc"

if [ "${SMOKE_NO_PYTHON:-0}" != 1 ] && command -v python3 >/dev/null 2>&1; then HAVE_PY=1; else HAVE_PY=0; fi

pass() { printf '  \033[32mPASS\033[0m %s\n' "$1"; }
fail() { printf '  \033[31mFAIL\033[0m %s\n' "$1" >&2; printf '\n\033[31mRESULTADO: FAIL\033[0m\n' >&2; exit 1; }
info() { printf '  .... %s\n' "$1"; }
step() { printf '\n%s\n' "$1"; }

# --- JSON ---------------------------------------------------------------------------------------------
# jget <chave|a.b.c>: valor escalar do JSON em stdin ("" se ausente). Fallback sem python3: usa a última chave.
jget() {
  if [ "$HAVE_PY" = 1 ]; then
    python3 -c '
import json, sys
try:
    d = json.load(sys.stdin)
    for k in sys.argv[1].split("."):
        d = d[int(k)] if isinstance(d, list) else d.get(k) if isinstance(d, dict) else None
    sys.stdout.write("" if d is None else (json.dumps(d) if isinstance(d, (dict, list, bool)) else str(d)))
except Exception:
    pass' "$1"
  else
    local key=${1##*.}
    sed -n -e "s/.*\"$key\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" \
           -e "s/.*\"$key\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p" | head -n 1
  fi
}
# jlen: tamanho de um array JSON no stdin.
jlen() {
  if [ "$HAVE_PY" = 1 ]; then
    python3 -c 'import json,sys
try:
    d=json.load(sys.stdin); print(len(d) if isinstance(d,list) else 0)
except Exception:
    print(0)'
  else
    { grep -o '"id"[[:space:]]*:' || true; } | wc -l | tr -d ' '
  fi
}
# jstr <texto>: escapa para uso dentro de aspas num JSON.
jstr() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'; }

# --- HTTP ---------------------------------------------------------------------------------------------
AUTH_HEADER=""
# call <timeout> <METHOD> <path|url> [args curl...]  -> grava o corpo em $BODY e imprime o status HTTP
# (000 quando não houve resposta: o próprio curl -w já imprime 000 em falha de conexão/timeout)
call() {
  local to=$1 method=$2 target=$3; shift 3
  local url=$target
  case "$target" in http://*|https://*) ;; *) url="$BASE_URL$target" ;; esac
  if [ -n "$AUTH_HEADER" ]; then
    curl -sS --noproxy '*' -m "$to" -X "$method" -H "$AUTH_HEADER" -o "$BODY" -w '%{http_code}' "$@" "$url" || true
  else
    curl -sS --noproxy '*' -m "$to" -X "$method" -o "$BODY" -w '%{http_code}' "$@" "$url" || true
  fi
}
body_excerpt() { head -c 300 "$BODY" 2>/dev/null | tr -d '\r' | tr '\n' ' '; }
expect() { # expect <rótulo> <status esperado> <status obtido>
  [ "$2" = "$3" ] && return 0
  fail "$1: esperado HTTP $2, obtido $3 — $(body_excerpt)"
}
expect_2xx() { case "$2" in 2??) return 0 ;; *) fail "$1: esperado HTTP 2xx, obtido $2 — $(body_excerpt)" ;; esac; }

login() {
  AUTH_HEADER=""
  local payload code token
  payload=$(printf '{"username":"%s","password":"%s"}' "$(jstr "$ROOT_USER")" "$(jstr "$ROOT_PASSWORD")")
  code=$(call 30 POST /api/auth/auth/login -H 'Content-Type: application/json' -d "$payload")
  expect "login de $ROOT_USER" 200 "$code"
  token=$(jget accessToken <"$BODY")
  [ -n "$token" ] || fail "login: resposta sem accessToken"
  AUTH_HEADER="Authorization: Bearer $token"
}

# total <path> -> totalElements de um endpoint paginado
total() {
  local code
  code=$(call 30 GET "$1")
  expect "GET $1" 200 "$code"
  jget totalElements <"$BODY"
}
# Contagens de referência -> variáveis globais C_USERS C_GROUPS C_TENANTS C_FIELDS C_AUDIT
count_all() {
  C_USERS=$(total '/api/auth/users?size=1&allTenants=true')
  C_GROUPS=$(total '/api/auth/groups?size=1')
  C_TENANTS=$(total '/api/auth/tenants?size=1')
  local code
  code=$(call 30 GET /api/core/custom-fields)
  expect "GET /api/core/custom-fields" 200 "$code"
  C_FIELDS=$(jlen <"$BODY")
  C_AUDIT=$(total '/api/core/audit?size=1')
  for v in "$C_USERS" "$C_GROUPS" "$C_TENANTS" "$C_FIELDS" "$C_AUDIT"; do
    case "$v" in ''|*[!0-9]*) fail "contagem inválida ('$v'): a resposta de algum endpoint não tem o formato esperado" ;; esac
  done
}
show_counts() { info "usuários=$C_USERS grupos=$C_GROUPS tenants=$C_TENANTS campos=$C_FIELDS auditoria=$C_AUDIT"; }

# wait_job <id> <rótulo> [tolerar404=0]: faz polling de /api/core/backups/jobs/{id}; ao retornar, $BODY tem o job final
wait_job() {
  local id=$1 label=$2 tolerate404=${3:-0} start now code status seen=0
  start=$(date +%s)
  while :; do
    code=$(call 30 GET "/api/core/backups/jobs/$id")
    case "$code" in
      200)
        seen=1
        status=$(jget status <"$BODY")
        case "$status" in
          SUCCEEDED) return 0 ;;
          FAILED) fail "$label: job FAILED — $(body_excerpt)" ;;
          *) ;;
        esac ;;
      401) login ;;  # token invalidado (ex.: os dados de auth foram substituídos pelo restore)
      404)
        if [ "$tolerate404" = 1 ] && [ "$seen" = 1 ]; then
          info "$label: o registro do job sumiu (o banco do core foi substituído) — seguindo para a verificação"
          return 0
        fi ;;
      000|502|503|504) ;;  # serviços reiniciando/atualizando rotas: tenta de novo
      *) fail "$label: HTTP $code ao consultar o job — $(body_excerpt)" ;;
    esac
    now=$(date +%s)
    [ $((now - start)) -lt "$JOB_TIMEOUT" ] || fail "$label: timeout de ${JOB_TIMEOUT}s aguardando o job $id"
    sleep 2
  done
}

# Extrai o id do job/upload do corpo atual
need_id() { # need_id <rótulo>
  local v
  v=$(jget id <"$BODY")
  [ -n "$v" ] || fail "$1: resposta sem 'id' — $(body_excerpt)"
  printf '%s' "$v"
}

if [ "${BACKUP_SMOKE_CONFIRM:-}" != "yes" ]; then
  printf 'Este smoke SUBSTITUI os dados da plataforma em %s (restore real, duas vezes).\n' "$BASE_URL" >&2
  printf 'Confirme que é um ambiente de desenvolvimento/teste:  BACKUP_SMOKE_CONFIRM=yes %s\n' "$0" >&2
  exit 2
fi

printf 'Olympus — smoke de backup/restauração em %s (JSON: %s)\n' "$BASE_URL" "$([ "$HAVE_PY" = 1 ] && echo python3 || echo grep/sed)"

step "1. Login como $ROOT_USER"
login
pass "login ok"

step "2. Contagens de referência"
count_all
B_USERS=$C_USERS; B_GROUPS=$C_GROUPS; B_TENANTS=$C_TENANTS; B_FIELDS=$C_FIELDS; B_AUDIT=$C_AUDIT
show_counts
[ "$B_USERS" -ge 1 ] || fail "esperado ao menos 1 usuário (rootuser)"
pass "contagens lidas"

step "3. Gerar backup com senha (POST /api/core/backups)"
REQ=$(printf '{"password":"%s","includeFiles":true,"includeModules":true}' "$(jstr "$BACKUP_PASSWORD")")
code=$(call 60 POST /api/core/backups -H 'Content-Type: application/json' -d "$REQ")
expect_2xx "criar backup" "$code"
JOB_ID=$(need_id "criar backup")
info "job de backup $JOB_ID — aguardando"
wait_job "$JOB_ID" "backup"
BACKUP_ID=$(jget backupId <"$BODY")
[ -n "$BACKUP_ID" ] || BACKUP_ID=$(jget id <"$BODY")
[ -n "$BACKUP_ID" ] || fail "backup: job SUCCEEDED sem backupId"
pass "backup gerado: $BACKUP_ID"

step "4. Baixar o arquivo por ticket"
code=$(call 30 POST "/api/core/backups/$BACKUP_ID/download-ticket" -H 'Content-Type: application/json' -d '{}')
expect_2xx "download-ticket" "$code"
TICKET_URL=$(jget url <"$BODY")
[ -n "$TICKET_URL" ] || fail "download-ticket: resposta sem 'url' — $(body_excerpt)"
case "$TICKET_URL" in
  http://*|https://*) DL_URL=$TICKET_URL ;;
  /api/*) DL_URL=$BASE_URL$TICKET_URL ;;
  /*) DL_URL=$BASE_URL/api$TICKET_URL ;;
  *) DL_URL=$BASE_URL/api/$TICKET_URL ;;
esac
# O ticket autoriza o download: não envia o header Authorization de propósito (prova que o ticket basta).
SAVED_AUTH=$AUTH_HEADER; AUTH_HEADER=""
code=$(curl -sS --noproxy '*' -m "$HTTP_TIMEOUT" -o "$ARCHIVE" -w '%{http_code}' "$DL_URL" || true)
AUTH_HEADER=$SAVED_AUTH
[ "$code" = 200 ] || fail "download: esperado HTTP 200, obtido $code — $(head -c 200 "$ARCHIVE" 2>/dev/null | tr '\n' ' ')"
SIZE=$(wc -c <"$ARCHIVE" | tr -d ' ')
[ "$SIZE" -gt 0 ] || fail "download: arquivo vazio"
pass "arquivo baixado ($SIZE bytes)"

step "5. Criar dados extras (devem sumir após o restore)"
EXTRA_GROUP="smoke-backup-$TS"
GBODY=$(printf '{"name":"%s","description":"smoke backup","permissions":["AUDIT_LIST"]}' "$EXTRA_GROUP")
code=$(call 30 POST /api/auth/groups -H 'Content-Type: application/json' -d "$GBODY")
expect "criar grupo extra" 201 "$code"
FBODY=$(printf '{"name":"smokebackup%s","label":"Smoke backup","type":"SELECT","options":["A","B"],"required":false,"sortOrder":99}' "$TS")
code=$(call 30 POST /api/core/custom-fields -H 'Content-Type: application/json' -d "$FBODY")
expect_2xx "criar campo customizado extra" "$code"
count_all
show_counts
[ "$C_GROUPS" -eq $((B_GROUPS + 1)) ] || fail "grupo extra não apareceu na contagem ($C_GROUPS vs $B_GROUPS)"
[ "$C_FIELDS" -eq $((B_FIELDS + 1)) ] || fail "campo extra não apareceu na contagem ($C_FIELDS vs $B_FIELDS)"
pass "grupo '$EXTRA_GROUP' e campo extra criados"

# upload_archive: envia o arquivo bruto e define UPLOAD_ID
upload_archive() {
  local code
  code=$(call "$HTTP_TIMEOUT" POST /api/core/backups/uploads \
    -H 'Content-Type: application/octet-stream' \
    -H "X-Backup-File-Name: $(basename "$ARCHIVE")" \
    --data-binary "@$ARCHIVE")
  expect_2xx "upload do backup" "$code"
  UPLOAD_ID=$(need_id "upload do backup")
}
# restore <dry|real> <rótulo>
do_restore() {
  local mode=$1 label=$2 payload code job
  if [ "$mode" = dry ]; then
    payload=$(printf '{"source":"UPLOAD","id":"%s","password":"%s","dryRun":true}' "$UPLOAD_ID" "$(jstr "$BACKUP_PASSWORD")")
  else
    payload=$(printf '{"source":"UPLOAD","id":"%s","password":"%s","dryRun":false,"confirmation":"RESTORE"}' "$UPLOAD_ID" "$(jstr "$BACKUP_PASSWORD")")
  fi
  code=$(call 120 POST /api/core/backups/restore -H 'Content-Type: application/json' -d "$payload")
  expect_2xx "$label (iniciar)" "$code"
  job=$(need_id "$label")
  info "job $job — aguardando"
  if [ "$mode" = dry ]; then wait_job "$job" "$label"; else wait_job "$job" "$label" 1; fi
}

step "6. Upload do arquivo (POST /api/core/backups/uploads, corpo bruto)"
upload_archive
pass "upload aceito (id $UPLOAD_ID)"

step "7. Restore em dry-run (não altera nada)"
do_restore dry "restore dry-run"
count_all
[ "$C_GROUPS" -eq $((B_GROUPS + 1)) ] || fail "o dry-run alterou os dados (grupos=$C_GROUPS)"
pass "dry-run concluído sem alterar dados"

step "8. Restore real (confirmation=RESTORE)"
do_restore real "restore"
pass "restore concluído"

step "9. Novo login e comparação com o estado do backup"
login
verify_state() { # verify_state <rótulo>
  count_all
  show_counts
  [ "$C_USERS" -eq "$B_USERS" ] || fail "$1: usuários $C_USERS != $B_USERS"
  [ "$C_GROUPS" -eq "$B_GROUPS" ] || fail "$1: grupos $C_GROUPS != $B_GROUPS"
  [ "$C_TENANTS" -eq "$B_TENANTS" ] || fail "$1: tenants $C_TENANTS != $B_TENANTS"
  [ "$C_FIELDS" -eq "$B_FIELDS" ] || fail "$1: campos customizados $C_FIELDS != $B_FIELDS"
  # A auditoria cresce com o uso (login, backup, restore): após o restore ela é >= à de antes do backup.
  [ "$C_AUDIT" -ge "$B_AUDIT" ] || fail "$1: auditoria $C_AUDIT < $B_AUDIT (eventos perdidos)"
  local code
  code=$(call 30 GET "/api/auth/groups?size=1&q=$EXTRA_GROUP")
  expect "$1: busca do grupo extra" 200 "$code"
  [ "$(jget totalElements <"$BODY")" = 0 ] || fail "$1: o grupo extra '$EXTRA_GROUP' ainda existe (o restore não substituiu os dados)"
  pass "$1: contagens iguais ao backup e grupo extra removido"
}
verify_state "após o 1º restore"

step "10. Segundo restore (idempotência)"
upload_archive
do_restore real "restore (2ª vez)"
login
verify_state "após o 2º restore"

if [ "${BACKUP_SMOKE_KEEP:-0}" = 1 ]; then
  mkdir -p "$ROOT_DIR/backups"
  cp "$ARCHIVE" "$ROOT_DIR/backups/"
  info "arquivo mantido em backups/$(basename "$ARCHIVE") (ignorado pelo git; a senha NÃO foi salva)"
fi

printf '\n\033[32mRESULTADO: PASS\033[0m — backup, download, upload, dry-run, restore e re-restore OK\n'
