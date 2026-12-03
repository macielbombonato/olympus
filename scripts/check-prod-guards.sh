#!/usr/bin/env bash
# Verifica (sem Docker) as travas que mantêm o mock OIDC e o issuer http:// fora de ambientes de produção:
#   1. nada de `mock-oidc` / `mock-oauth2-server` em docker-compose.gcp.yml, k8s/, deploy/ (Heroku), scripts/gcp,
#      scripts/heroku, docker/caddy e .env.gcp.example;
#   2. docker-compose.gcp.yml força OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=false para o auth-service;
#   3. nenhum arquivo de produção (.env.gcp.example, deploy/, k8s/) define OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=true
#      nem OLYMPUS_ENV=local; .env.gcp.example define OLYMPUS_ENV com um valor diferente de `local`;
#   4. docker-compose.yml: serviços do mock só no profile `mock-oidc`, porta só em 127.0.0.1 e issuer http:// desligado
#      por padrão; .env.example traz o mock e o issuer inseguro desligados.
# Chamado por quality/security/scan-iac.sh (job `fast` do CI). Saída: 0 = ok, 1 = violações.
#   scripts/check-prod-guards.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

FAILS=0
fail() { printf 'FAIL  %s\n' "$*" >&2; FAILS=$((FAILS + 1)); }
ok() { printf 'ok    %s\n' "$*"; }

# Caminhos de produção/implantação que existem neste checkout.
PROD_PATHS=()
for p in docker-compose.gcp.yml k8s deploy scripts/gcp scripts/heroku docker/caddy .env.gcp.example; do
  [ -e "$p" ] && PROD_PATHS+=("$p")
done

# 1) Mock fora de produção
hits=$(grep -rIniE 'mock-oidc|mock-oauth2-server' "${PROD_PATHS[@]}" 2>/dev/null || true)
if [ -n "$hits" ]; then
  fail "mock OIDC referenciado em arquivos de produção/implantação:"
  printf '      %s\n' "$hits" >&2
else
  ok "nenhuma referência ao mock OIDC em: ${PROD_PATHS[*]}"
fi

# 2) Override GCP força o issuer inseguro desligado
if grep -qE '^[[:space:]]+OLYMPUS_SSO_ALLOW_INSECURE_ISSUER:[[:space:]]*"?false"?[[:space:]]*(#.*)?$' docker-compose.gcp.yml; then
  ok "docker-compose.gcp.yml força OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=false"
else
  fail "docker-compose.gcp.yml deve definir OLYMPUS_SSO_ALLOW_INSECURE_ISSUER: \"false\" no auth-service"
fi

# 3) Valores perigosos em arquivos de produção
bad=$(grep -rIniE '^[[:space:]]*(export[[:space:]]+)?(OLYMPUS_SSO_ALLOW_INSECURE_ISSUER[[:space:]]*[=:][[:space:]]*["'\'']?true|OLYMPUS_ENV[[:space:]]*=[[:space:]]*["'\'']?local)' \
  .env.gcp.example deploy k8s scripts/gcp scripts/heroku 2>/dev/null || true)
bad_yaml=$(grep -rIniE 'OLYMPUS_SSO_ALLOW_INSECURE_ISSUER' k8s deploy scripts/gcp scripts/heroku 2>/dev/null \
  | grep -iE 'true' || true)
if [ -n "$bad$bad_yaml" ]; then
  fail "arquivo de produção habilita issuer http:// ou OLYMPUS_ENV=local:"
  printf '      %s\n' "$bad" "$bad_yaml" >&2
else
  ok "nenhum arquivo de produção habilita issuer http:// nem OLYMPUS_ENV=local"
fi
if grep -qE '^OLYMPUS_ENV=[^l#[:space:]]' .env.gcp.example; then
  ok ".env.gcp.example define OLYMPUS_ENV diferente de local"
else
  fail ".env.gcp.example deve definir OLYMPUS_ENV=production (ou outro valor diferente de local)"
fi

# 4) docker-compose.yml e .env.example (desenvolvimento) com padrões seguros
if grep -q '^  profiles: \["mock-oidc"\]$' docker-compose.yml \
   && grep -q '<<: \*mock-oidc' docker-compose.yml; then
  ok "docker-compose.yml: serviços do mock herdam profiles [\"mock-oidc\"]"
else
  fail "docker-compose.yml: mock-oidc/mock-oidc-guard devem herdar x-mock-oidc com profiles [\"mock-oidc\"]"
fi
if grep -q '"127.0.0.1:\${OLYMPUS_MOCK_OIDC_PORT' docker-compose.yml \
   && ! grep -qE '^[[:space:]]*-[[:space:]]*"?\$\{OLYMPUS_MOCK_OIDC_PORT' docker-compose.yml; then
  ok "docker-compose.yml: porta do mock publicada só em 127.0.0.1"
else
  fail "docker-compose.yml: a porta do mock deve ser publicada somente em 127.0.0.1"
fi
if grep -q 'OLYMPUS_SSO_ALLOW_INSECURE_ISSUER: \${OLYMPUS_SSO_ALLOW_INSECURE_ISSUER:-false}' docker-compose.yml; then
  ok "docker-compose.yml: OLYMPUS_SSO_ALLOW_INSECURE_ISSUER padrão false"
else
  fail "docker-compose.yml: auth-service deve usar OLYMPUS_SSO_ALLOW_INSECURE_ISSUER com padrão :-false"
fi
if grep -qE '^OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=false$' .env.example \
   && grep -qE '^OLYMPUS_MOCK_OIDC_ENABLED=false$' .env.example; then
  ok ".env.example: mock e issuer inseguro desligados por padrão"
else
  fail ".env.example deve trazer OLYMPUS_SSO_ALLOW_INSECURE_ISSUER=false e OLYMPUS_MOCK_OIDC_ENABLED=false"
fi
if grep -qE '^    context: \./docker/mock-oidc$' docker-compose.yml \
   && grep -qE '^FROM node:[0-9]+-alpine' docker/mock-oidc/Dockerfile \
   && grep -qE '^USER node$' docker/mock-oidc/Dockerfile; then
  ok "docker-compose.yml/docker/mock-oidc: mock construído localmente (Node, usuário não-root, sem imagem externa solta)"
else
  fail "docker-compose.yml deve construir o mock de ./docker/mock-oidc, cuja imagem usa FROM node:<n>-alpine e USER node"
fi
if grep -qE "env.OLYMPUS_ENV !== 'local'" docker/mock-oidc/server.mjs \
   && grep -qE "OLYMPUS_MOCK_OIDC_ENABLED !== 'true'" docker/mock-oidc/server.mjs; then
  ok "docker/mock-oidc/server.mjs: recusa iniciar fora de OLYMPUS_ENV=local / sem OLYMPUS_MOCK_OIDC_ENABLED=true"
else
  fail "docker/mock-oidc/server.mjs deve recusar iniciar fora de OLYMPUS_ENV=local e sem OLYMPUS_MOCK_OIDC_ENABLED=true"
fi

if [ "$FAILS" -gt 0 ]; then
  printf '\ncheck-prod-guards: %d violação(ões)\n' "$FAILS" >&2
  exit 1
fi
echo "check-prod-guards: OK"
