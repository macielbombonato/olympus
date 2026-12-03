# Mock OIDC do Olympus — SOMENTE DESENVOLVIMENTO LOCAL (docs/sso.md#teste-local-com-o-mock-oidc).
# Sem dependências npm: só Node (node:http / node:crypto).
FROM node:22-alpine

WORKDIR /app
COPY server.mjs ./

# Usuário não-root fornecido pela imagem oficial do Node.
USER node
ENV NODE_ENV=production
CMD ["node", "server.mjs"]

HEALTHCHECK --interval=10s --timeout=3s --start-period=5s --retries=6 \
  CMD wget -q -O /dev/null "http://127.0.0.1:${OLYMPUS_MOCK_OIDC_PORT:-9099}/isalive" || exit 1
