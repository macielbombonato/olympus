# Scripts utilitários (`scripts/`)

Automação de scaffolding, verificação completa, segurança, build protegido e testes ponta a ponta da plataforma Olympus.

| Script | Uso típico | Descrição |
| --- | --- | --- |
| `new-module.sh` | `./scripts/new-module.sh ../olympus-billing billing 8091 [prefix]` | Gera um repositório de módulo independente a partir de `templates/module/` (inclui app, Flyway, testes com `sdk.testing.*`, Dockerfiles, `k8s/`, pasta `quality/` completa e CI `.github/workflows/module-ci.yml`) |
| `smoke-test.sh` | `./scripts/smoke-test.sh` | Executa teste E2E via gateway (`:8088`): login, JWKS, registro/saúde de módulo, rotas dinâmicas, permissões, prevenção contra escalação de privilégio, rotação de refresh token, auditoria, arquivos, campos customizados e `api-smoke.sh` |
| `verify.sh` | `scripts/verify.sh` | Replica o job rápido de CI: `mvn verify` (JaCoCo ≥90%/80%) + frontend (`typecheck`, `lint`, `test:coverage`, `build`) + `quality/security/build-time.sh` |
| `security-check.sh` | `scripts/security-check.sh [--heavy]` | Atalho direto para `quality/security/build-time.sh` |
| `build-secure.sh` | `NVD_API_KEY=... scripts/build-secure.sh [--full] [serviço...]` | Constrói imagens Docker com `SECURITY_SCAN=true`, passando `NVD_API_KEY` via BuildKit secret (nunca gravado em histórico da imagem) |
| `check-prod-guards.sh` | `scripts/check-prod-guards.sh` | Sem Docker: garante que o mock OIDC e o issuer SSO `http://` não aparecem em `docker-compose.gcp.yml`, `k8s/`, `deploy/` nem nos `.env` de produção (também roda dentro de `quality/security/scan-iac.sh`) |
| `lint-shell.sh` | `scripts/lint-shell.sh` | Valida sintaxe (`bash -n`) e boas práticas (`shellcheck`, local ou via imagem Docker pinada) em todos os `.sh` rastreados |
| `gcp/*.sh` | `PROJECT_ID=... ./scripts/gcp/create-vm.sh` | Deploy e reconstrução em **1 VM do GCP** com Docker Compose: `create-vm.sh` (infra idempotente), `vm-startup.sh`, `up.sh`, `up-modules.sh`, `backup-to-gcs.sh`, `secrets.sh`, `gen-env.sh` — veja [`docs/deploy-gcp-docker.md`](../docs/deploy-gcp-docker.md) |
| `heroku/olympus-heroku.sh` | `scripts/heroku/olympus-heroku.sh create\|config\|deploy\|status` | Deploy no **Heroku** (5 apps com stack `container`, Heroku Postgres, Config Vars com segredos gerados e nunca impressos, build `linux/amd64` + push + release). Configuração em `deploy/heroku/heroku.env` — veja [`docs/deploy-heroku.md`](../docs/deploy-heroku.md) |

## Variáveis úteis nos scripts

- `SKIP_SECURITY=1 scripts/verify.sh` — pula a etapa build-time Docker (útil offline/sem daemon Docker).
- `SKIP_FRONTEND=1 scripts/verify.sh` — pula build/testes do frontend.
- `SKIP_SECURITY=1 ./scripts/smoke-test.sh` — pula a bateria de `api-smoke.sh` ao fim do smoke test.
- `IAC_SKIP_TRIVY=1 scripts/verify.sh` — pula apenas o `aquasec/trivy` na etapa de IaC se o EDR corporativo bloquear o container localmente.
