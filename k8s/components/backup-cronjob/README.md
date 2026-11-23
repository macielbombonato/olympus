# Componente `backup-cronjob` (opcional)

Backup diário e automático do Olympus para armazenamento externo — pensado para clusters que são
**destruídos periodicamente** (ex.: a cada 90 dias). Documentação completa: seção
"Backup e restauração" em [`k8s/README.md`](../../README.md) e `docs/backup-restore.md`.

```mermaid
flowchart LR
  CJ[CronJob 02:00] --> F[initContainer fetch<br/>curlimages/curl]
  F -- "POST /internal/backups<br/>X-Internal-Key" --> C[core-service:8083]
  C -- "auth/registry/core + uploads + módulos" --> B[(PVC core-backups)]
  F -- "GET /internal/backups/{id}/download" --> C
  F --> E[(emptyDir)]
  E --> U[container upload]
  U --> S[(S3 / GCS / Azure / rclone)]
```

## Habilitar no overlay prod

```bash
cp k8s/components/backup-cronjob/secrets.env.example    k8s/components/backup-cronjob/secrets.env
cp k8s/components/backup-cronjob/s3-secrets.env.example k8s/components/backup-cronjob/s3-secrets.env
$EDITOR k8s/components/backup-cronjob/secrets.env k8s/components/backup-cronjob/s3-secrets.env  # ignorados pelo git
```

Em `k8s/overlays/prod/kustomization.yaml` (diretamente nele — não num overlay empilhado sobre o prod, senão as referências
ao Secret `olympus-secrets` com hash não são reescritas):

```yaml
components:
  - ../../components/backup-cronjob          # + um destino alternativo, se quiser (abaixo)
patches:                       # destino do bucket (um generator `behavior: merge` não enxerga o ConfigMap do componente)
  - target: { kind: ConfigMap, name: olympus-backup-config }
    patch: |-
      - op: replace
        path: /data/BACKUP_S3_URI
        value: s3://meu-bucket/olympus/prod/
```

```bash
kubectl kustomize k8s/overlays/prod | less     # conferir
kubectl apply -k k8s/overlays/prod
kubectl -n olympus create job --from=cronjob/olympus-backup backup-teste-$(date +%s)   # disparo manual
kubectl -n olympus logs -f job/backup-teste-… -c fetch      # depois: -c upload
```

## Destinos alternativos (substituem o container `upload`)

| Destino | Componente (listar **depois** do `backup-cronjob`) | Credenciais (arquivo ignorado pelo git) |
|---|---|---|
| S3 / S3-compatível (padrão) | — (já incluso; `BACKUP_S3_ENDPOINT` p/ MinIO, R2…) | `s3-secrets.env` |
| Google Cloud Storage | `../../components/backup-cronjob/alternatives/gcs` | `alternatives/gcs/gcs-key.json` |
| Azure Blob Storage | `../../components/backup-cronjob/alternatives/azure` | `alternatives/azure/azure-secrets.env` |
| rclone (SFTP, B2, Drive…) | `../../components/backup-cronjob/alternatives/rclone` | `alternatives/rclone/rclone-secrets.env` |

Cada alternativa traz um `*.example` com placeholders. O componente base continua gerando o Secret
`olympus-backup-s3`; ao usar outro destino crie um `s3-secrets.env` vazio (`touch`).

## Retenção

O core-service aplica retenção **local** (`OLYMPUS_BACKUP_RETENTION_COUNT`, `OLYMPUS_BACKUP_RETENTION_DAYS`).
No destino externo use uma *lifecycle rule* do bucket (S3 Lifecycle, GCS Object Lifecycle, Azure Lifecycle
Management) — o uploader recebe permissão somente de escrita e nunca apaga.

## Segurança

- Sempre defina `OLYMPUS_BACKUP_PASSWORD`: o arquivo passa a ser `.zip.enc` (AES-256-GCM + PBKDF2).
  **Guarde a senha fora do cluster** — sem ela o backup é irrecuperável.
- Pod não-root, `readOnlyRootFilesystem`, `drop ALL`, seccomp `RuntimeDefault`, sem token de service account.
- Pods rotulados `part-of=olympus` + `component=backup` alcançam `core-service:8083` pela NetworkPolicy
  `allow-olympus-internal`; o endpoint `/internal/**` não passa pelo gateway/Ingress e exige `X-Internal-Key`.
