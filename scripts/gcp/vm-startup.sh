#!/usr/bin/env bash
# Startup script da VM (metadado `startup-script`, roda como root a cada boot; idempotente).
# Instala Docker + Compose, swap, atualizações automáticas, clona o Olympus e (se olympus-autostart=true) chama up.sh.
# Log: /var/log/olympus-startup.log  (acompanhar: sudo tail -f /var/log/olympus-startup.log)
# Metadados lidos (definidos por create-vm.sh): olympus-repo, olympus-autostart. Sem segredos neste arquivo.
set -euo pipefail
exec >>/var/log/olympus-startup.log 2>&1

# ---------- variáveis ----------
OLYMPUS_HOME=/opt/olympus
SWAP_GB=2                       # rede de segurança contra falta de memória (build Maven + 4 JVMs)
# --------------------------------

md() {
  curl -fsS -H 'Metadata-Flavor: Google' "http://metadata.google.internal/computeMetadata/v1/instance/attributes/$1" 2>/dev/null || true
}
echo "=== olympus startup $(date -u +%FT%TZ) ==="
export DEBIAN_FRONTEND=noninteractive

# 1) Pacotes base + atualizações automáticas de segurança
apt-get update -y
apt-get install -y ca-certificates curl git openssl cron gnupg unattended-upgrades
# gcloud (usado para Secret Manager/Cloud Storage): já vem em muitas imagens; instala se faltar
if ! command -v gcloud >/dev/null; then
  curl -fsSL https://packages.cloud.google.com/apt/doc/apt-key.gpg | gpg --dearmor -o /usr/share/keyrings/cloud.google.gpg
  echo "deb [signed-by=/usr/share/keyrings/cloud.google.gpg] https://packages.cloud.google.com/apt cloud-sdk main" \
    >/etc/apt/sources.list.d/google-cloud-sdk.list
  apt-get update -y
  apt-get install -y google-cloud-cli
fi

# 2) Docker Engine + Compose v2 (repositório oficial; o override gcp exige Compose >= 2.24)
if ! command -v docker >/dev/null || ! docker compose version >/dev/null 2>&1; then
  . /etc/os-release
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL "https://download.docker.com/linux/${ID}/gpg" -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/${ID} ${VERSION_CODENAME} stable" \
    >/etc/apt/sources.list.d/docker.list
  apt-get update -y
  apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
fi
# Limita o tamanho dos logs dos containers (evita encher o disco)
if [ ! -f /etc/docker/daemon.json ]; then
  printf '{"log-driver":"json-file","log-opts":{"max-size":"10m","max-file":"3"}}\n' >/etc/docker/daemon.json
  systemctl restart docker
fi
systemctl enable --now docker

# 3) Swap
if ! swapon --show | grep -q .; then
  fallocate -l "${SWAP_GB}G" /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >>/etc/fstab
fi

# 4) Clone do Olympus (repo privado: token no Secret Manager `olympus-git-token`, criado por create-vm.sh)
REPO_URL="$(md olympus-repo)"
mkdir -p "$OLYMPUS_HOME"
if [ ! -d "$OLYMPUS_HOME/olympus/.git" ]; then
  [ -n "$REPO_URL" ] || { echo "metadado olympus-repo ausente"; exit 1; }
  TOKEN="$(gcloud secrets versions access latest --secret=olympus-git-token 2>/dev/null || true)"
  if [ -n "$TOKEN" ]; then
    git -c "http.extraheader=Authorization: Basic $(printf 'x-access-token:%s' "$TOKEN" | base64 -w0)" clone "$REPO_URL" "$OLYMPUS_HOME/olympus"
  else
    git clone "$REPO_URL" "$OLYMPUS_HOME/olympus"
  fi
fi
chmod +x "$OLYMPUS_HOME"/olympus/scripts/gcp/*.sh

# 5) Sobe tudo (build + containers + módulos + cron de backup)
if [ "$(md olympus-autostart)" = "true" ]; then
  "$OLYMPUS_HOME/olympus/scripts/gcp/up.sh"
else
  echo "olympus-autostart != true: nada foi iniciado. Rode: sudo $OLYMPUS_HOME/olympus/scripts/gcp/up.sh"
fi
echo "=== olympus startup concluído $(date -u +%FT%TZ) ==="
