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
FROM nginx:1.28-alpine
# Upstream for /api/** (no trailing slash: the /api prefix must be forwarded as-is).
ENV GATEWAY_URL=http://gateway:8080
# The official image renders /etc/nginx/templates/*.template into /etc/nginx/conf.d/ with envsubst,
# substituting only variables that are defined in the environment (so $host, $uri... are untouched).
RUN rm -f /etc/nginx/conf.d/default.conf
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY nginx/security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
  CMD ["sh", "-c", "wget -qO- http://127.0.0.1/healthz >/dev/null || exit 1"]
