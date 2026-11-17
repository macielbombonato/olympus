FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN mvn -B -q package -DskipTests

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
