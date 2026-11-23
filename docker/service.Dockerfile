# syntax=docker/dockerfile:1.7
# Shared image recipe for every Spring Boot service of the reactor (build context = repository root).
#   docker build -f docker/service.Dockerfile --build-arg SERVICE=auth-service -t olympus/auth-service .
# Optional build-time security gate (docs/quality-security.md), off by default:
#   docker build -f docker/service.Dockerfile --build-arg SERVICE=auth-service --build-arg SECURITY_SCAN=true \
#     [--build-arg SECURITY_SCAN_LEVEL=full] [--secret id=nvd_api_key,env=NVD_API_KEY] -t olympus/auth-service .

FROM maven:3.9-eclipse-temurin-21 AS build
ARG SERVICE
WORKDIR /src
COPY pom.xml ./
COPY platform platform
COPY services services
# The root pom lists `coverage` in <modules>; Maven loads every declared module before applying -pl/-am, so its
# pom must exist in the build context (it is pom-only and never built here because -am excludes it).
COPY coverage/pom.xml coverage/pom.xml
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl services/${SERVICE} -am package -DskipTests \
 && cp services/${SERVICE}/target/${SERVICE}-*-SNAPSHOT.jar /app.jar

# Security gate, declared after the package step so its args never invalidate the build cache. When
# SECURITY_SCAN=false this RUN is a no-op and the runtime stage below is byte-for-byte the same image.
#   fast: OWASP Dependency-Check of the service's dependency tree (fails on CVSS >= severity floor)
#   full: fast + SpotBugs/FindSecBugs security detectors (fails on any finding with rank within the severity)
# Plugin coordinates mirror quality/versions.env.
ARG SECURITY_SCAN=false
ARG SECURITY_SCAN_LEVEL=fast
ARG SECURITY_SCAN_SEVERITY=HIGH
ARG DEPENDENCY_CHECK_PLUGIN=org.owasp:dependency-check-maven:13.0.0
ARG SPOTBUGS_PLUGIN=com.github.spotbugs:spotbugs-maven-plugin:4.10.5.0
ARG FINDSECBUGS_ARTIFACT=com.h3xstream.findsecbugs:findsecbugs-plugin:1.14.0
RUN --mount=type=cache,target=/root/.m2 \
    --mount=type=cache,id=olympus-dependency-check-data,target=/odc-data,sharing=locked \
    --mount=type=secret,id=nvd_api_key,required=false \
    --mount=type=bind,source=quality/security/config,target=/quality-config \
    if [ "$SECURITY_SCAN" = "true" ]; then \
      set -e; \
      case "$SECURITY_SCAN_SEVERITY" in CRITICAL) cvss=9; rank=4 ;; MEDIUM) cvss=4; rank=14 ;; LOW) cvss=0.1; rank=20 ;; *) cvss=7; rank=9 ;; esac; \
      key=$(cat /run/secrets/nvd_api_key 2>/dev/null || true); \
      echo "SECURITY_SCAN: Dependency-Check for ${SERVICE} (fail on CVSS >= $cvss)"; \
      mvn -B -pl services/${SERVICE} -am "$DEPENDENCY_CHECK_PLUGIN:aggregate" \
        -DdataDirectory=/odc-data -DfailBuildOnCVSS="$cvss" -Dformats=HTML,JSON -Dodc.outputDirectory=/security-reports \
        -DsuppressionFiles=/quality-config/dependency-check-suppressions.xml \
        -DossIndexAnalyzerEnabled=false -DnodeAuditAnalyzerEnabled=false -DnodeAnalyzerEnabled=false \
        -DyarnAuditAnalyzerEnabled=false -DpnpmAuditAnalyzerEnabled=false -DretireJsAnalyzerEnabled=false \
        -DassemblyAnalyzerEnabled=false ${key:+-DnvdApiKey="$key"}; \
      if [ "$SECURITY_SCAN_LEVEL" = "full" ]; then \
        echo "SECURITY_SCAN: SpotBugs + FindSecBugs for ${SERVICE} (fail on rank <= $rank)"; \
        mvn -B -q -N dependency:copy -Dartifact="$FINDSECBUGS_ARTIFACT" -DoutputDirectory=/tmp/fsb; \
        mvn -B -pl services/${SERVICE} -am compile "$SPOTBUGS_PLUGIN:check" -DskipTests -Djacoco.skip=true \
          -Dspotbugs.pluginList="$(ls /tmp/fsb/findsecbugs-plugin-*.jar)" \
          -Dspotbugs.includeFilterFile=/quality-config/spotbugs-security-include.xml \
          -Dspotbugs.excludeFilterFile=/quality-config/spotbugs-security-exclude.xml \
          -Dspotbugs.effort=Max -Dspotbugs.threshold=Low -Dspotbugs.maxRank="$rank" -Dspotbugs.failOnError=true; \
      fi; \
    fi

FROM eclipse-temurin:21-jre-alpine
ARG SERVICE
LABEL org.opencontainers.image.title="olympus/${SERVICE}" \
      org.opencontainers.image.source="https://github.com/macielbombonato/apolo"
# UID/GID 1000 matches the securityContext of the Kubernetes manifests.
# Every volume mount point must exist here, owned by olympus: Docker initializes an empty named volume with the
# owner of the image directory it is mounted on, and creates a missing one as root (unwritable for uid 1000).
RUN addgroup -g 1000 olympus \
 && adduser -u 1000 -G olympus -D -h /app olympus \
 && mkdir -p /data/files /data/backups \
 && chown -R olympus:olympus /data
WORKDIR /app
COPY --from=build --chown=olympus:olympus /app.jar /app/app.jar
USER 1000:1000
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
