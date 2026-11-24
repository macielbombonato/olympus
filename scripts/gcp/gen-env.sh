#!/usr/bin/env bash
# Gera o .env de produção a partir de .env.gcp.example, trocando os placeholders TROCAR_* por segredos reais.
# Roda na VM (ou em qualquer máquina com openssl). NUNCA sobrescreve um .env existente.
#
#   ./scripts/gcp/gen-env.sh                      # domínio do metadado `olympus-domain`; se vazio, <ip>.sslip.io
#   ./scripts/gcp/gen-env.sh olympus.exemplo.com  # domínio explícito
#   ./scripts/gcp/gen-env.sh :80                  # só HTTP (sem TLS; não recomendado)
set -euo pipefail

# ---------- variáveis ----------
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TEMPLATE="$ROOT/.env.gcp.example"
TARGET="${ENV_FILE:-$ROOT/.env}"
# --------------------------------

# shellcheck source=scripts/gcp/lib.sh
. "$(dirname "$0")/lib.sh"

[ ! -f "$TARGET" ] || die "$TARGET já existe — não vou sobrescrever (apague-o conscientemente se quiser gerar outro)."
command -v openssl >/dev/null || die "openssl é obrigatório."

HOST="${1:-${DOMAIN:-$(meta_attr olympus-domain)}}"
IP="$(curl -fsS -m 3 -H 'Metadata-Flavor: Google' \
  http://metadata.google.internal/computeMetadata/v1/instance/network-interfaces/0/access-configs/0/external-ip 2>/dev/null || true)"
if [ -z "$HOST" ]; then
  [ -n "$IP" ] || die "Sem domínio e sem IP externo detectado. Informe o domínio: $0 olympus.exemplo.com"
  HOST="${IP//./-}.sslip.io"
  log "Sem domínio: usando $HOST (sslip.io resolve para $IP)."
fi

if [ "$HOST" = ":80" ]; then
  PUBLIC_URL="http://${IP:-localhost}"
  warn "Modo só HTTP (:80): senhas trafegam em texto claro. Confira OLYMPUS_PUBLIC_URL no .env ($PUBLIC_URL)."
else
  PUBLIC_URL="https://$HOST"
fi

cp "$TEMPLATE" "$TARGET"
chmod 600 "$TARGET"

# Troca o valor de KEY (linha KEY=...) sem interpretar escapes: o valor viaja por variável de ambiente.
setv() {
  local tmp
  tmp="$(mktemp)"
  V="$2" awk -v k="$1" 'BEGIN{FS=OFS="="} $1==k{print k"="ENVIRON["V"]; next} {print}' "$TARGET" >"$tmp"
  cat "$tmp" >"$TARGET"
  rm -f "$tmp"
}

JWT_PEM="$(openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 2>/dev/null | awk 'BEGIN{ORS=""} {printf "%s\\n", $0}')"

setv SITE_ADDRESS "$HOST"
setv OLYMPUS_PUBLIC_URL "$PUBLIC_URL"
setv POSTGRES_PASSWORD "$(openssl rand -hex 24)"
setv OLYMPUS_INTERNAL_KEY "$(openssl rand -hex 32)"
setv OLYMPUS_ROOT_PASSWORD "Oly-$(openssl rand -hex 10)"
setv OLYMPUS_ENCRYPTION_KEY "$(openssl rand -base64 32)"
setv OLYMPUS_JWT_PRIVATE_KEY "'$JWT_PEM'"
setv OLYMPUS_BACKUP_PASSWORD "$(openssl rand -hex 16)"

! grep -v '^#' "$TARGET" | grep -q 'TROCAR_' || die "Sobrou placeholder TROCAR_* em $TARGET — revise o modelo."

log ".env gerado em $TARGET (permissão 600)."
log "GUARDE NO SEU COFRE DE SENHAS: OLYMPUS_ROOT_PASSWORD e OLYMPUS_BACKUP_PASSWORD (sem a segunda, os backups .zip.enc não abrem)."
