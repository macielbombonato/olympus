# syntax=docker/dockerfile:1.7
#
# Baixa olympus-module-sdk do GitHub Packages (padrão: versão móvel `latest` — veja docs/adr/0011).
# Credenciais entram exclusivamente via BuildKit secrets (nunca ARG/ENV que vaze em camadas da imagem):
#   1. Arquivo settings.xml: docker build --secret id=maven_settings,src="$HOME/.m2/settings.xml" .
#   2. Ou env GITHUB_TOKEN / GITHUB_ACTOR: docker compose up -d --build
# Para fixar versão SemVer: docker build --build-arg OLYMPUS_SDK_VERSION=1.2.3 ...
FROM maven:3.9.16-eclipse-temurin-21 AS build
ARG OLYMPUS_SDK_VERSION=latest
ARG OLYMPUS_SDK_REPO=macielbombonato/olympus
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2/repository \
    --mount=type=secret,id=maven_settings,target=/run/secrets/maven_settings.xml,required=false \
    --mount=type=secret,id=github_actor,required=false \
    --mount=type=secret,id=github_token,required=false \
    set -eu; \
    if [ "$OLYMPUS_SDK_VERSION" = "latest" ]; then \
        rm -rf /root/.m2/repository/net/bombonato/olympus/olympus-module-sdk/latest; \
    fi; \
    set -- -B -q package -DskipTests \
        "-Dolympus.sdk.version=$OLYMPUS_SDK_VERSION" \
        "-Dolympus.sdk.repo=$OLYMPUS_SDK_REPO"; \
    TMP_SETTINGS=""; \
    if [ -s /run/secrets/maven_settings.xml ]; then \
        set -- -s /run/secrets/maven_settings.xml "$@"; \
    elif [ -s /run/secrets/github_token ]; then \
        ACTOR="x-access-token"; \
        if [ -s /run/secrets/github_actor ]; then ACTOR="$(tr -d '\r\n' < /run/secrets/github_actor)"; fi; \
        TOKEN="$(tr -d '\r\n' < /run/secrets/github_token)"; \
        TMP_SETTINGS="/tmp/olympus-settings.xml"; \
        printf '%s\n' \
            '<settings><servers><server>' \
            '  <id>github</id>' \
            "  <username>${ACTOR}</username>" \
            "  <password>${TOKEN}</password>" \
            '</server></servers></settings>' > "$TMP_SETTINGS"; \
        set -- -s "$TMP_SETTINGS" "$@"; \
    fi; \
    mvn "$@"; \
    rm -f "$TMP_SETTINGS"

FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache curl \
    && addgroup -S -g 1000 olympus \
    && adduser -S -u 1000 -G olympus olympus
WORKDIR /app
COPY --from=build --chown=olympus:olympus /src/target/example-module.jar /app/example-module.jar
USER 1000:1000
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=3s --start-period=25s --retries=3 \
    CMD ["sh", "-c", "curl -fsS http://localhost:8090/actuator/health/liveness || exit 1"]
ENTRYPOINT ["java", "-jar", "/app/example-module.jar"]
