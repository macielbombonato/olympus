# syntax=docker/dockerfile:1.7
#
# Where olympus-module-sdk comes from (docs/adr/0009 in the Olympus repo):
#  1. From source, via the named build context "olympus-sdk" pointing at <olympus>/platform/olympus-module-sdk.
#     docker-compose.yml passes it (OLYMPUS_SDK_DIR); by hand: docker build --build-context olympus-sdk=<dir> .
#  2. Otherwise from a Maven repository (GitHub Packages): pass a settings.xml with the token as a BuildKit secret:
#     docker build --secret id=maven_settings,src=$HOME/.m2/settings.xml .
#
# Default stage for "olympus-sdk": empty. A named build context with the same name replaces it.
FROM scratch AS olympus-sdk
COPY .dockerignore /.no-sdk-source

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY --from=olympus-sdk / /sdk/
RUN --mount=type=cache,target=/root/.m2/repository \
    if [ -f /sdk/pom.xml ]; then mvn -B -q -f /sdk/pom.xml install -DskipTests; fi
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2/repository \
    --mount=type=secret,id=maven_settings,target=/root/.m2/settings.xml,required=false \
    mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache curl \
    && addgroup -S olympus \
    && adduser -S olympus -G olympus
WORKDIR /app
COPY --from=build --chown=olympus:olympus /src/target/example-module.jar /app/example-module.jar
USER olympus
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=3s --start-period=25s --retries=3 \
    CMD curl -fsS http://localhost:8090/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "-jar", "/app/example-module.jar"]
