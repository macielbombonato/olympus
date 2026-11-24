# syntax=docker/dockerfile:1

# ---- build ----
FROM node:22-alpine AS build
# pipefail: a failing command on the left of a pipe must fail the RUN (BusyBox ash supports it).
SHELL ["/bin/ash", "-o", "pipefail", "-c"]
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

# Optional build-time security gate (docs/quality-security.md), off by default. Declared after the build so
# its args never invalidate the cache; with SECURITY_SCAN=false this RUN is a no-op and the runtime image is
# unchanged. fast = production dependencies only (--omit=dev), full = every dependency.
#   docker build --build-arg SECURITY_SCAN=true [--build-arg SECURITY_SCAN_LEVEL=full] -t olympus/frontend frontend
ARG SECURITY_SCAN=false
ARG SECURITY_SCAN_LEVEL=fast
ARG SECURITY_SCAN_SEVERITY=HIGH
RUN if [ "$SECURITY_SCAN" = "true" ]; then \
      set -e; \
      level=$(echo "$SECURITY_SCAN_SEVERITY" | tr '[:upper:]' '[:lower:]'); [ "$level" = medium ] && level=moderate; \
      omit="--omit=dev"; [ "$SECURITY_SCAN_LEVEL" = "full" ] && omit=""; \
      echo "SECURITY_SCAN: npm audit $omit --audit-level=$level"; \
      npm audit $omit --audit-level="$level"; \
    fi

# ---- runtime ----
# Unprivileged variant of the official image: runs as uid 101 on :8080, pid and temp paths under /tmp, /etc/nginx
# owned by uid 101 (so the template below can be rendered without root). Kubernetes runs it with a read-only root
# filesystem plus emptyDir mounts on /tmp, /var/cache/nginx and /etc/nginx/conf.d (k8s/base/frontend.yaml).
FROM nginxinc/nginx-unprivileged:1.28-alpine
# Upstream for /api/** (no trailing slash: the /api prefix must be forwarded as-is). GATEWAY_HOST_HEADER is the Host
# sent upstream: the literal nginx variable $host by default; a gateway on another Heroku app needs its own hostname
# (docs/deploy-heroku.md). PORT is the listen port; Heroku replaces it at runtime.
ENV GATEWAY_URL=http://gateway:8080 \
    GATEWAY_HOST_HEADER=\$host \
    PORT=8080
# The official image renders /etc/nginx/templates/*.template into /etc/nginx/conf.d/ with envsubst,
# substituting only variables that are defined in the environment (so $host, $uri... are untouched).
RUN rm -f /etc/nginx/conf.d/default.conf
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY nginx/security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --chmod=0755 nginx/15-olympus-listen.envsh /docker-entrypoint.d/15-olympus-listen.envsh
COPY --chmod=0755 nginx/olympus-entrypoint.sh /usr/local/bin/olympus-entrypoint.sh
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
  CMD ["sh", "-c", "wget -qO- http://127.0.0.1:${PORT:-8080}/healthz >/dev/null || exit 1"]
# Same uid as the base image, declared here so the image never falls back to root (Trivy DS-0002, kube runAsUser 101).
USER 101
# Wraps the official entrypoint (see olympus-entrypoint.sh). Setting ENTRYPOINT resets the base CMD, so it is repeated.
ENTRYPOINT ["/usr/local/bin/olympus-entrypoint.sh"]
CMD ["nginx", "-g", "daemon off;"]
