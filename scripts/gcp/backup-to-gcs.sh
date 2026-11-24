#!/usr/bin/env bash
# Backup NÃO interativo: gera o backup completo da plataforma (endpoint interno do core-service) e envia ao bucket.
#   sudo /opt/olympus/olympus/scripts/gcp/backup-to-gcs.sh                 # backup agora
#   sudo /opt/olympus/olympus/scripts/gcp/backup-to-gcs.sh --install-cron  # agenda 1x/dia (05:17 UTC = 02:17 BRT)
#
# Mecanismo REAL (docs/backup-restore.md §8, InternalBackupsController): POST /internal/backups (síncrono, X-Internal-Key,
# só na rede Docker; o gateway bloqueia /internal/**) -> GET /internal/backups/{id}/download. Nada de endpoint novo.
# O arquivo sai criptografado (.zip.enc) se OLYMPUS_BACKUP_PASSWORD estiver no .env. Restaure sempre pela UI (/settings).
#
# Também: (a) pg_dump criptografado dos bancos de módulos que informarem os campos de banco em modules.txt;
#         (b) cópia opcional para um 2º destino (EXTRA_DEST=gs://outro-bucket/...), útil se o PROJETO inteiro for apagado.
set -euo pipefail

# ---------- variáveis ----------
CURL_IMAGE="${CURL_IMAGE:-curlimages/curl:8.11.1}"       # mesma imagem do CronJob k8s (curl para a rede olympus-net)
CORE_URL="${CORE_URL:-http://core-service:8083}"
CRON_FILE="/etc/cron.d/olympus-backup"
MODULES_LIST="${MODULES_LIST:-$(dirname "$0")/modules.txt}"
# --------------------------------

# shellcheck source=scripts/gcp/lib.sh
. "$(dirname "$0")/lib.sh"
HERE="$(cd "$(dirname "$0")" && pwd)"

BUCKET="${BACKUP_BUCKET:-$(meta_attr olympus-bucket)}"
EXTRA_DEST="${EXTRA_DEST:-}"

if [ "${1:-}" = "--install-cron" ]; then
  [ -n "$BUCKET" ] || { warn "Sem bucket (metadado olympus-bucket / BACKUP_BUCKET): backup automático NÃO agendado."; exit 0; }
  printf '17 5 * * * root BACKUP_BUCKET=%s %s >>/var/log/olympus-backup.log 2>&1\n' "$BUCKET" "$HERE/backup-to-gcs.sh" >"$CRON_FILE"
  chmod 644 "$CRON_FILE"
  log "Backup diário agendado em $CRON_FILE -> gs://$BUCKET/backups/"
  exit 0
fi

[ -n "$BUCKET" ] || die "Defina BACKUP_BUCKET (ou o metadado olympus-bucket da VM)."
KEY="$(env_get OLYMPUS_INTERNAL_KEY)"
PASSWORD="$(env_get OLYMPUS_BACKUP_PASSWORD)"
[ -n "$KEY" ] || die "OLYMPUS_INTERNAL_KEY não encontrada em $REPO_DIR/.env."
case "$PASSWORD" in *'"'*|*'\'*) die "OLYMPUS_BACKUP_PASSWORD não pode conter aspas nem barra invertida." ;; esac

umask 077
WORK="$(mktemp -d /var/tmp/olympus-backup.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"

# curl dentro de um container na rede olympus-net (a chave interna vai por stdin: não aparece na lista de processos)
net_curl() {
  docker run --rm -i --user "$(id -u):$(id -g)" --network olympus-net -v "$WORK:/work" "$CURL_IMAGE" "$@"
}
auth_cfg() { printf 'header = "X-Internal-Key: %s"\n' "$KEY"; }

if [ -n "$PASSWORD" ]; then
  printf '{"password":"%s","includeFiles":true,"includeModules":true}' "$PASSWORD" >"$WORK/request.json"
else
  warn "OLYMPUS_BACKUP_PASSWORD vazio: o backup será gerado SEM criptografia."
  printf '{"includeFiles":true,"includeModules":true}' >"$WORK/request.json"
fi

log "Gerando backup (síncrono; pode levar alguns minutos)..."
HTTP="$(auth_cfg | net_curl -sS -K - -m 3000 -o /work/job.json -w '%{http_code}' -X POST \
  -H 'Content-Type: application/json' --data-binary @/work/request.json "$CORE_URL/internal/backups" || true)"
rm -f "$WORK/request.json"
if [ "$HTTP" != "200" ] || ! grep -q '"status"[[:space:]]*:[[:space:]]*"SUCCEEDED"' "$WORK/job.json"; then
  head -c 1500 "$WORK/job.json" >&2 || true
  die "backup falhou (HTTP ${HTTP:-???}). Veja: docker compose logs core-service"
fi
ID="$(sed -n 's/.*"backupId"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "$WORK/job.json" | head -n 1)"
case "$ID" in ""|*[!A-Za-z0-9._-]*) die "backupId ausente/inválido na resposta do core." ;; esac

log "Baixando backup $ID..."
auth_cfg | net_curl -sS -f -K - -m 3000 -OJ --output-dir /work "$CORE_URL/internal/backups/$ID/download"
FILE="$(find "$WORK" -maxdepth 1 -name 'olympus-backup-*.zip*' -printf '%f\n' | head -n 1)"
[ -n "$FILE" ] && [ -s "$WORK/$FILE" ] || die "arquivo de backup vazio/ausente após o download."

log "Enviando $FILE ($(du -h "$WORK/$FILE" | cut -f1)) para gs://$BUCKET/backups/"
gcloud storage cp "$WORK/$FILE" "gs://$BUCKET/backups/$FILE"
if [ -n "$EXTRA_DEST" ]; then gcloud storage cp "$WORK/$FILE" "${EXTRA_DEST%/}/$FILE"; fi

# pg_dump (criptografado com a senha de backup) dos módulos que informaram serviço/usuário/banco em modules.txt
if [ -f "$MODULES_LIST" ]; then
  while read -r url dir svc dbuser dbname _ <&3; do
    case "${url:-}" in ""|\#*) continue ;; esac
    [ -n "${svc:-}" ] && [ -n "${dbuser:-}" ] && [ -n "${dbname:-}" ] || continue
    out="$WORK/$dir-$STAMP.dump"
    log "pg_dump do módulo $dir ($svc/$dbname)..."
    if (cd "$MODULES_DIR/$dir" && docker compose exec -T "$svc" pg_dump -U "$dbuser" -Fc "$dbname") >"$out"; then
      if [ -n "$PASSWORD" ]; then
        PW="$PASSWORD" openssl enc -aes-256-cbc -pbkdf2 -salt -pass env:PW -in "$out" -out "$out.enc"
        rm -f "$out"; out="$out.enc"
      fi
      gcloud storage cp "$out" "gs://$BUCKET/modules/$(basename "$out")"
    else
      warn "pg_dump do módulo $dir falhou (segue)."
    fi
  done 3<"$MODULES_LIST"
fi

log "OK: gs://$BUCKET/backups/$FILE"
