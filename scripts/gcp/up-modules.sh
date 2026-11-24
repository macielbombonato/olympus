#!/usr/bin/env bash
# Clona (se faltar) e sobe cada módulo listado em modules.txt, na rede externa olympus-net. Idempotente.
#   sudo /opt/olympus/olympus/scripts/gcp/up-modules.sh
#   sudo PULL=1 .../up-modules.sh        # atualiza (git pull) antes de subir
# Cada módulo é um projeto Compose independente: se um falhar, os outros e o Olympus continuam no ar.
# O módulo já cadastrado no admin (ou restaurado pelo backup) volta sozinho; só o PRIMEIRO cadastro é manual
# (Módulos → Registrar → URL interna http://<container>:<porta>, ex. http://vm-module:8090).
set -euo pipefail

# ---------- variáveis ----------
MODULES_LIST="${MODULES_LIST:-$(dirname "$0")/modules.txt}"
# --------------------------------

# shellcheck source=scripts/gcp/lib.sh
. "$(dirname "$0")/lib.sh"

docker network inspect olympus-net >/dev/null 2>&1 || die "Rede olympus-net inexistente: suba o Olympus antes (up.sh)."

# Cria o .env do módulo a partir do .env.example: senha do banco aleatória (o banco do módulo nasce vazio na VM nova)
# e, se o módulo compila o SDK a partir do código-fonte, aponta OLYMPUS_SDK_DIR para o clone do Olympus.
prepare_module_env() {
  local dir="$1" example="$1/.env.example" pw
  [ -f "$dir/.env" ] && return 0
  [ -f "$example" ] || { warn "$dir sem .env.example — crie o .env à mão."; return 0; }
  pw="$(openssl rand -hex 16)"
  (umask 077; sed "s/^DB_PASSWORD=.*/DB_PASSWORD=$pw/" "$example" >"$dir/.env")
  if grep -q 'OLYMPUS_SDK_DIR' "$example"; then
    printf 'OLYMPUS_SDK_DIR=%s\n' "$REPO_DIR/platform/olympus-module-sdk" >>"$dir/.env"
  fi
  if grep -Eq '^(GITHUB_TOKEN|MAVEN_SETTINGS_FILE)=' "$example"; then
    warn "$dir precisa de GITHUB_TOKEN/MAVEN_SETTINGS_FILE no .env (SDK via GitHub Packages) — edite $dir/.env e rode de novo."
  fi
}

failed=()
count=0
while read -r url dir _ <&3; do
  case "${url:-}" in ""|\#*) continue ;; esac
  [ -n "${dir:-}" ] || { warn "linha inválida em $MODULES_LIST (faltou <pasta>): $url"; continue; }
  count=$((count + 1))
  target="$MODULES_DIR/$dir"
  log "== módulo $dir =="
  if git_sync "$url" "$target" && prepare_module_env "$target" \
     && (cd "$target" && docker compose up -d --build --remove-orphans --wait --wait-timeout "${WAIT_TIMEOUT:-600}"); then
    log "módulo $dir no ar."
  else
    warn "módulo $dir FALHOU (os demais seguem). Logs: cd $target && docker compose logs --tail 100"
    failed+=("$dir")
  fi
done 3<"$MODULES_LIST"

[ "$count" -gt 0 ] || log "Nenhum módulo em $MODULES_LIST (adicione linhas para subir módulos)."
[ "${#failed[@]}" -eq 0 ] || die "módulos com falha: ${failed[*]}"
