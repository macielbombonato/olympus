#!/usr/bin/env bash
# Guarda/recupera o .env de produção no Secret Manager (sobrevive à VM; o próximo ciclo de 90 dias reaproveita os mesmos segredos).
#   ./scripts/gcp/secrets.sh push   # envia o .env atual como nova versão do segredo
#   ./scripts/gcp/secrets.sh pull   # baixa a última versão para .env (não sobrescreve um .env existente)
# O segredo (ENV_SECRET) é criado por scripts/gcp/create-vm.sh. Roda na VM com a conta de serviço olympus-vm.
set -euo pipefail

# shellcheck source=scripts/gcp/lib.sh
. "$(dirname "$0")/lib.sh"

TARGET="$REPO_DIR/.env"

case "${1:-}" in
  push)
    [ -f "$TARGET" ] || die "$TARGET não existe."
    gcloud secrets versions add "$ENV_SECRET" --data-file="$TARGET" >/dev/null
    log "Enviado: $TARGET -> Secret Manager ($ENV_SECRET)."
    ;;
  pull)
    [ ! -f "$TARGET" ] || die "$TARGET já existe — não vou sobrescrever."
    umask 077
    gcloud secrets versions access latest --secret="$ENV_SECRET" >"$TARGET.tmp" 2>/dev/null \
      || { rm -f "$TARGET.tmp"; die "Segredo '$ENV_SECRET' sem versões (primeiro ciclo?)."; }
    mv "$TARGET.tmp" "$TARGET"
    chmod 600 "$TARGET"
    log "Recuperado: Secret Manager ($ENV_SECRET) -> $TARGET."
    ;;
  *)
    die "uso: $0 push|pull"
    ;;
esac
