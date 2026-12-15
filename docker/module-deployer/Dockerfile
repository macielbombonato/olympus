# Olympus Module Deployer — serviço OPT-IN (ativado apenas com docker-compose.deployer.yml).
# Constrói e gerencia módulos Olympus (Git HTTPS ou upload .zip) via Docker Compose.
# Sem dependências npm externas: usa apenas módulos nativos do Node 22 + git, docker-cli, docker-cli-compose e unzip.
FROM node:22-alpine

RUN apk add --no-cache git docker-cli docker-cli-compose unzip

WORKDIR /app
COPY package.json server.mjs ./

RUN mkdir -p /data/modules

ENV NODE_ENV=production
EXPOSE 8099

HEALTHCHECK --interval=15s --timeout=3s --start-period=5s --retries=4 \
  CMD wget -q -O /dev/null "http://127.0.0.1:${OLYMPUS_DEPLOYER_PORT:-8099}/health" || exit 1

CMD ["node", "server.mjs"]
