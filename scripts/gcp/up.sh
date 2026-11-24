#!/usr/bin/env bash
# Sobe (ou atualiza) TUDO na VM: garante o .env, sobe o Olympus e depois os módulos. Idempotente.
#   sudo /opt/olympus/olympus/scripts/gcp/up.sh            # sobe / reaplica
#   sudo PULL=1 /opt/olympus/olympus/scripts/gcp/up.sh     # antes, git pull do Olympus e dos módulos (atualização)
# Roda sozinho no 1º boot da VM (via vm-startup.sh) e a cada reboot.
#
# NUNCA use `docker compose down -v` (apaga pgdata/files/backups). Para parar: `docker compose stop`.
set -euo pipefail

# ---------- variáveis ----------
export COMPOSE_PARALLEL_LIMIT="${COMPOSE_PARALLEL_LIMIT:-2}"   # menos builds Maven simultâneos = menos pico de RAM
WAIT_TIMEOUT="${WAIT_TIMEOUT:-900}"                            # segundos esperando os containers ficarem saudáveis
# --------------------------------

# shellcheck source=scripts/gcp/lib.sh
. "$(dirname "$0")/lib.sh"
HERE="$(cd "$(dirname "$0")" && pwd)"

cd "$REPO_DIR"
if [ "${PULL:-0}" = "1" ]; then git_sync "$(git remote get-url origin)" "$REPO_DIR"; fi

# 1) .env: já existe? senão tenta o Secret Manager (ciclo anterior); senão gera um novo e guarda no Secret Manager.
if [ ! -f .env ]; then
  if "$HERE/secrets.sh" pull; then
    log "Reaproveitando o .env do ciclo anterior (Secret Manager)."
  else
    "$HERE/gen-env.sh"
    "$HERE/secrets.sh" push || warn "Não consegui guardar o .env no Secret Manager — copie-o manualmente para o seu cofre."
  fi
fi

# 2) Olympus (usa COMPOSE_FILE do .env: docker-compose.yml + docker-compose.gcp.yml)
log "Subindo o Olympus (a 1ª vez leva ~10 min: build Maven + frontend)..."
docker compose up -d --build --remove-orphans --wait --wait-timeout "$WAIT_TIMEOUT"

# 3) Módulos (a falha de um módulo não derruba o resto)
"$HERE/up-modules.sh" || warn "Algum módulo falhou (veja acima); o Olympus continua no ar."

# 4) Backup automático diário para o bucket (só se o bucket foi informado ao criar a VM)
"$HERE/backup-to-gcs.sh" --install-cron || true

log "Pronto: $(env_get OLYMPUS_PUBLIC_URL)   (usuário: rootuser; senha: OLYMPUS_ROOT_PASSWORD do .env)"
