# syntax=docker/dockerfile:1.7
# Shared image recipe for every Spring Boot service of the reactor (build context = repository root).
#   docker build -f docker/service.Dockerfile --build-arg SERVICE=auth-service -t olympus/auth-service .

FROM maven:3.9-eclipse-temurin-21 AS build
ARG SERVICE
WORKDIR /src
COPY pom.xml ./
COPY platform platform
COPY services services
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl services/${SERVICE} -am package -DskipTests \
 && cp services/${SERVICE}/target/${SERVICE}-*-SNAPSHOT.jar /app.jar

FROM eclipse-temurin:21-jre-alpine
ARG SERVICE
LABEL org.opencontainers.image.title="olympus/${SERVICE}" \
      org.opencontainers.image.source="https://github.com/macielbombonato/apolo"
# UID/GID 1000 matches the securityContext of the Kubernetes manifests.
RUN addgroup -g 1000 olympus \
 && adduser -u 1000 -G olympus -D -h /app olympus \
 && mkdir -p /data/files \
 && chown -R olympus:olympus /data
WORKDIR /app
COPY --from=build --chown=olympus:olympus /app.jar /app/app.jar
USER 1000:1000
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
