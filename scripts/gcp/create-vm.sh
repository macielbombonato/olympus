#!/usr/bin/env bash
# Cria TODA a infraestrutura GCP do Olympus (1 VM + IP fixo + firewall + bucket de backup + segredo + conta de serviço).
# Idempotente: pode rodar de novo; o que já existe é mantido. Rode no Cloud Shell (console GCP, ícone >_) ou onde houver gcloud.
#
#   PROJECT_ID=meu-projeto DOMAIN=olympus.exemplo.com ./scripts/gcp/create-vm.sh
#   PROJECT_ID=meu-projeto ./scripts/gcp/create-vm.sh          # sem domínio: acesso por <ip>.sslip.io (HTTPS automático)
#
# Pré-requisitos: projeto criado com faturamento vinculado; você com papel Owner/Editor no projeto. Guia: docs/deploy-gcp-docker.md
set -euo pipefail

# ---------- variáveis (sobrescreva por ambiente) ----------
PROJECT_ID="${PROJECT_ID:?defina PROJECT_ID (ex.: PROJECT_ID=meu-projeto $0)}"
REGION="${REGION:-southamerica-east1}"        # São Paulo. Mais barato: us-central1
ZONE="${ZONE:-${REGION}-b}"
VM_NAME="${VM_NAME:-olympus}"
MACHINE_TYPE="${MACHINE_TYPE:-e2-standard-2}"  # 2 vCPU / 8 GB. Mais barato: e2-medium (4 GB; justo para build + módulos)
DISK_GB="${DISK_GB:-50}"
DISK_TYPE="${DISK_TYPE:-pd-balanced}"
DOMAIN="${DOMAIN:-}"                           # vazio = <ip>.sslip.io
REPO_URL="${REPO_URL:-https://github.com/macielbombonato/olympus.git}"
BUCKET="${BUCKET:-${PROJECT_ID}-olympus-backups}"
BACKUP_RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-120}"   # regra de ciclo de vida do bucket
SA_NAME="${SA_NAME:-olympus-vm}"
ADDRESS_NAME="${ADDRESS_NAME:-olympus-ip}"
AUTOSTART="${AUTOSTART:-true}"                 # a VM já sobe o Olympus sozinha no 1º boot
SNAPSHOT_SCHEDULE="${SNAPSHOT_SCHEDULE:-true}" # snapshot diário do disco (7 dias): rede de segurança extra
HARDEN_DEFAULT_FW="${HARDEN_DEFAULT_FW:-true}" # remove default-allow-ssh/rdp (SSH passa a ser só via IAP)
GIT_TOKEN="${GIT_TOKEN:-}"                     # opcional: token HTTPS (leitura) se o repositório for privado
# -----------------------------------------------------------

G=(--project="$PROJECT_ID" --quiet)
SA_EMAIL="${SA_NAME}@${PROJECT_ID}.iam.gserviceaccount.com"
HERE="$(cd "$(dirname "$0")" && pwd)"
say() { printf '\n==> %s\n' "$*"; }

say "1/8 APIs (Compute Engine, Secret Manager, IAP)"
gcloud services enable compute.googleapis.com secretmanager.googleapis.com iap.googleapis.com "${G[@]}"

say "2/8 IP externo estático ($ADDRESS_NAME)"
gcloud compute addresses describe "$ADDRESS_NAME" --region="$REGION" "${G[@]}" >/dev/null 2>&1 \
  || gcloud compute addresses create "$ADDRESS_NAME" --region="$REGION" "${G[@]}"
IP="$(gcloud compute addresses describe "$ADDRESS_NAME" --region="$REGION" --format='value(address)' "${G[@]}")"
echo "IP: $IP"
if [ -n "$DOMAIN" ]; then
  echo ">>> Crie AGORA no seu DNS o registro  A  $DOMAIN -> $IP  (o Caddy tenta emitir o certificado de novo até o DNS propagar)."
else
  echo ">>> Sem domínio: o acesso será https://${IP//./-}.sslip.io"
fi

say "3/8 Firewall (80/443 públicos; SSH só pelo IAP)"
gcloud compute firewall-rules describe olympus-allow-web "${G[@]}" >/dev/null 2>&1 \
  || gcloud compute firewall-rules create olympus-allow-web --network=default --direction=INGRESS \
       --allow=tcp:80,tcp:443 --source-ranges=0.0.0.0/0 --target-tags=olympus "${G[@]}"
gcloud compute firewall-rules describe olympus-allow-iap-ssh "${G[@]}" >/dev/null 2>&1 \
  || gcloud compute firewall-rules create olympus-allow-iap-ssh --network=default --direction=INGRESS \
       --allow=tcp:22 --source-ranges=35.235.240.0/20 --target-tags=olympus "${G[@]}"
if [ "$HARDEN_DEFAULT_FW" = "true" ]; then
  for r in default-allow-ssh default-allow-rdp; do
    if gcloud compute firewall-rules describe "$r" "${G[@]}" >/dev/null 2>&1; then
      gcloud compute firewall-rules delete "$r" "${G[@]}"
    fi
  done
fi

say "4/8 Bucket de backups (gs://$BUCKET, privado)"
if ! gcloud storage buckets describe "gs://$BUCKET" "${G[@]}" >/dev/null 2>&1; then
  gcloud storage buckets create "gs://$BUCKET" --location="$REGION" --uniform-bucket-level-access \
    --public-access-prevention "${G[@]}"
fi
LIFECYCLE="$(mktemp)"
trap 'rm -f "$LIFECYCLE"' EXIT
printf '{"rule":[{"action":{"type":"Delete"},"condition":{"age":%s}}]}\n' "$BACKUP_RETENTION_DAYS" >"$LIFECYCLE"
gcloud storage buckets update "gs://$BUCKET" --lifecycle-file="$LIFECYCLE" "${G[@]}"

say "5/8 Conta de serviço da VM ($SA_NAME) com o mínimo de permissões"
gcloud iam service-accounts describe "$SA_EMAIL" "${G[@]}" >/dev/null 2>&1 \
  || gcloud iam service-accounts create "$SA_NAME" --display-name="Olympus VM" "${G[@]}"
for _ in 1 2 3 4 5 6; do   # a conta leva alguns segundos para propagar
  gcloud iam service-accounts describe "$SA_EMAIL" "${G[@]}" >/dev/null 2>&1 && break
  sleep 5
done
gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" --member="serviceAccount:$SA_EMAIL" \
  --role=roles/storage.objectUser "${G[@]}" >/dev/null

say "6/8 Segredos (Secret Manager): .env de produção e, opcionalmente, token do git"
gcloud secrets describe olympus-env "${G[@]}" >/dev/null 2>&1 \
  || gcloud secrets create olympus-env --replication-policy=automatic "${G[@]}"
gcloud secrets add-iam-policy-binding olympus-env --member="serviceAccount:$SA_EMAIL" \
  --role=roles/secretmanager.secretAccessor "${G[@]}" >/dev/null
gcloud secrets add-iam-policy-binding olympus-env --member="serviceAccount:$SA_EMAIL" \
  --role=roles/secretmanager.secretVersionAdder "${G[@]}" >/dev/null
if [ -n "$GIT_TOKEN" ]; then
  gcloud secrets describe olympus-git-token "${G[@]}" >/dev/null 2>&1 \
    || gcloud secrets create olympus-git-token --replication-policy=automatic "${G[@]}"
  printf '%s' "$GIT_TOKEN" | gcloud secrets versions add olympus-git-token --data-file=- "${G[@]}" >/dev/null
  gcloud secrets add-iam-policy-binding olympus-git-token --member="serviceAccount:$SA_EMAIL" \
    --role=roles/secretmanager.secretAccessor "${G[@]}" >/dev/null
fi

say "7/8 VM $VM_NAME ($MACHINE_TYPE, disco ${DISK_GB} GB)"
if gcloud compute instances describe "$VM_NAME" --zone="$ZONE" "${G[@]}" >/dev/null 2>&1; then
  echo "VM já existe — mantida (para recriar: apague a VM e rode este script de novo)."
else
  gcloud compute instances create "$VM_NAME" --zone="$ZONE" --machine-type="$MACHINE_TYPE" \
    --image-family=debian-12 --image-project=debian-cloud \
    --boot-disk-size="${DISK_GB}GB" --boot-disk-type="$DISK_TYPE" --boot-disk-auto-delete \
    --address="$ADDRESS_NAME" --tags=olympus \
    --service-account="$SA_EMAIL" --scopes=cloud-platform \
    --shielded-secure-boot --shielded-vtpm --shielded-integrity-monitoring \
    --metadata="olympus-repo=$REPO_URL,olympus-domain=$DOMAIN,olympus-bucket=$BUCKET,olympus-autostart=$AUTOSTART" \
    --metadata-from-file="startup-script=$HERE/vm-startup.sh" "${G[@]}"
fi

say "8/8 Snapshot diário do disco (rede de segurança)"
if [ "$SNAPSHOT_SCHEDULE" = "true" ]; then
  gcloud compute resource-policies describe olympus-daily --region="$REGION" "${G[@]}" >/dev/null 2>&1 \
    || gcloud compute resource-policies create snapshot-schedule olympus-daily --region="$REGION" \
         --max-retention-days=7 --daily-schedule --start-time=06:00 "${G[@]}"
  gcloud compute disks add-resource-policies "$VM_NAME" --zone="$ZONE" --resource-policies=olympus-daily "${G[@]}" \
    2>/dev/null || echo "(snapshot já associado ao disco)"
fi

URL="https://${DOMAIN:-${IP//./-}.sslip.io}"
cat <<MSG

Pronto. A VM está instalando Docker e buildando o Olympus sozinha (~10-15 min).
  Acompanhar : gcloud compute ssh $VM_NAME --zone=$ZONE --tunnel-through-iap --project=$PROJECT_ID -- sudo tail -f /var/log/olympus-startup.log
  Endereço   : $URL
  rootuser   : gcloud compute ssh $VM_NAME --zone=$ZONE --tunnel-through-iap --project=$PROJECT_ID -- "sudo grep -E '^(OLYMPUS_ROOT_PASSWORD|OLYMPUS_BACKUP_PASSWORD)=' /opt/olympus/olympus/.env"
  Bucket     : gs://$BUCKET   (anote OLYMPUS_ROOT_PASSWORD e OLYMPUS_BACKUP_PASSWORD no seu cofre)
MSG
