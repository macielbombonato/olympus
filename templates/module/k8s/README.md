# Módulo no Kubernetes (`k8s/`)

Este diretório implanta `olympus/example-module` (porta `8090`) no mesmo namespace da plataforma Olympus, **com PostgreSQL próprio** (`example-db`, StatefulSet + Service headless + PVC). Uma `NetworkPolicy` permite acesso à porta `5432` apenas pelos pods `example-module` — a plataforma e outros módulos não acessam esse banco.

## Build da imagem com o SDK do GitHub Packages

Na raiz do repositório do módulo (passando seu `settings.xml` ou `GITHUB_TOKEN` com escopo `read:packages` via BuildKit secret):

```bash
# Opção A: usando ~/.m2/settings.xml (com server id "github")
docker build --secret id=maven_settings,src="$HOME/.m2/settings.xml" -t olympus/example-module:latest .

# Opção B: usando variável GITHUB_TOKEN exportada
GITHUB_TOKEN=ghp_... docker build --secret id=github_token -t olympus/example-module:latest .

# Opcional: fixar uma versão SemVer publicada do SDK em vez de `latest`
docker build --build-arg OLYMPUS_SDK_VERSION=1.0.0 --secret id=maven_settings,src="$HOME/.m2/settings.xml" -t olympus/example-module:1.0.0 .
```

## Deploy via Kustomize

```bash
kubectl apply -k k8s -n olympus-dev
kubectl -n olympus-dev rollout status statefulset/example-db
kubectl -n olympus-dev rollout status deploy/example-module
kubectl -n olympus-dev logs deploy/example-module | grep "Register in Olympus"
```

> **Credenciais em ambientes compartilhados / produção:** `kustomization.yaml` traz literais de desenvolvimento apenas para testes locais. Antes de publicar em cluster compartilhado, copie `db-secrets.env.example` para `db-secrets.env` (`cp db-secrets.env.example db-secrets.env`, já listado no `.gitignore`), preencha uma senha forte e troque `literals:` por `envs: [db-secrets.env]` (ou use um gerenciador de segredos externo).
>
> **Mac Apple Silicon / GKE (`amd64`):** ao construir imagens localmente para nós `linux/amd64` do GKE, use `docker buildx build --platform linux/amd64 ... --push`. Guia completo passo a passo (Artifact Registry, Cloud SQL, namespace separado e troubleshooting): [`docs/deploy-modules-k8s.md`](https://github.com/macielbombonato/olympus/blob/main/docs/deploy-modules-k8s.md).

## Registro na UI administrativa do Olympus

Acesse **Módulos → Registrar módulo**:

| Campo | Valor |
| --- | --- |
| Base URL | `http://example-module:8090` (DNS do Service no mesmo namespace do gateway/registry) |
| Importar manifest | Ativado (lê `http://example-module:8090/.well-known/module-manifest`) |

O gateway atualizará suas rotas dentro do intervalo `OLYMPUS_ROUTES_REFRESH` e passará a servir o módulo em `/api/modules/example/**`.

Se o módulo for implantado em outro namespace, informe o FQDN completo (`http://example-module.<namespace>.svc.cluster.local:8090`) e ajuste as `NetworkPolicy` do namespace.

Para alterar a tag/registry da imagem em produção:

```bash
cd k8s && kustomize edit set image olympus/example-module=<registry>/example-module:<tag>
```
