# syntax=docker/dockerfile:1.7
# Olympus quality runner: todas as ferramentas da bateria de qualidade/segurança (quality/battery) numa imagem
# multi-arch (linux/amd64 e linux/arm64), para rodar tudo em qualquer máquina que tenha apenas o Docker.
#   quality/runner/run.sh build        # constrói com as versões de quality/versions.env (--build-arg)
# Contexto de build = quality/runner/ (o .dockerignore só deixa passar certs/*.crt). Documentação: README.md ao lado.
#
# Origem de cada ferramenta (nada de `latest`; versões = defaults abaixo, espelho de quality/versions.env):
#   imagens oficiais fixadas (integridade pelo digest do registry), via COPY --from:
#     JDK 21 Temurin + Maven  <- MAVEN_IMAGE         Docker CLI + compose + buildx <- DOCKER_CLI_IMAGE
#     hadolint <- HADOLINT_IMAGE   shellcheck <- SHELLCHECK_IMAGE   kube-linter <- KUBE_LINTER_IMAGE   syft <- SYFT_IMAGE
#   downloads verificados com sha256:
#     gitleaks     github.com/gitleaks/gitleaks/releases        (gitleaks_<v>_checksums.txt do release)
#     nuclei       github.com/projectdiscovery/nuclei/releases  (nuclei_<v>_checksums.txt do release)
#     osv-scanner  github.com/google/osv-scanner/releases       (osv-scanner_SHA256SUMS do release)
#     kubectl      dl.k8s.io/release                            (<binário>.sha256 publicado ao lado)
#     semgrep-rules github.com/semgrep/semgrep-rules (commit)   (sha256 fixado em versions.env: não há release)
#     nikto        github.com/sullo/nikto (tag)                 (sha256 fixado em versions.env: não há checksum)
#   semgrep: PyPI (semgrep==<v>, wheel manylinux) num venv em /opt/olympus-tools/pytools.
# Layout esperado por quality/battery/lib.mjs (BATTERY_TOOLS_DIR): bin/, pytools/bin/, semgrep-rules/, nikto/program/,
# e diretórios graváveis home/, osv-db/ e nuclei-templates/ (volumes nomeados no docker-compose.yml).
# Sem ZAP nativo nem Trivy nativo: com o Docker acessível a bateria usa as imagens ZAP_IMAGE/TRIVY_IMAGE em containers
# irmãos (quality/security/runtime/zap.sh, scan-iac.sh), que é sempre o caso dentro do runner.

ARG QUALITY_RUNNER_BASE_IMAGE=node:22.22.3-trixie-slim
ARG MAVEN_IMAGE=maven:3.9.16-eclipse-temurin-21
ARG DOCKER_CLI_IMAGE=docker:29.9.3-cli
ARG HADOLINT_IMAGE=hadolint/hadolint:v2.15.1
ARG SHELLCHECK_IMAGE=koalaman/shellcheck:v0.11.0
ARG KUBE_LINTER_IMAGE=stackrox/kube-linter:v0.8.3
ARG SYFT_IMAGE=anchore/syft:v1.57.2

FROM ${MAVEN_IMAGE} AS maven
FROM ${DOCKER_CLI_IMAGE} AS docker-cli
FROM ${HADOLINT_IMAGE} AS hadolint
FROM ${SHELLCHECK_IMAGE} AS shellcheck
FROM ${KUBE_LINTER_IMAGE} AS kube-linter
FROM ${SYFT_IMAGE} AS syft

FROM ${QUALITY_RUNNER_BASE_IMAGE}
ARG TARGETARCH
ARG GITLEAKS_VERSION=8.30.1
ARG NUCLEI_VERSION=3.11.1
ARG OSV_SCANNER_VERSION=2.7.1
ARG KUBECTL_VERSION=1.36.1
ARG SEMGREP_VERSION=1.186.0
ARG SEMGREP_RULES_REF=2fc50a25e019418af75a87b7ec026f6e9f4e3257
ARG SEMGREP_RULES_SHA256=14266d0de45effbf7b6f82c68daab4e494194ccd8f08d56dd6e5057bacc67658
ARG NIKTO_VERSION=2.6.1
ARG NIKTO_ARCHIVE_SHA256=d1ca1acb05d81a5a6f374c0afdd76b33afa0089278631a20673c0210a71d992f

SHELL ["/bin/bash", "-o", "pipefail", "-c"]
ENV LANG=C.UTF-8 \
    HOME=/home/runner \
    JAVA_HOME=/opt/java/openjdk \
    MAVEN_HOME=/usr/share/maven \
    BATTERY_TOOLS_DIR=/opt/olympus-tools \
    BATTERY_MVN="mvn -B" \
    PATH=/opt/olympus-tools/bin:/opt/olympus-tools/pytools/bin:/opt/java/openjdk/bin:/usr/share/maven/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    OLYMPUS_QUALITY_RUNNER=1 \
    SEMGREP_SEND_METRICS=off \
    DOCKER_CLI_HINTS=false \
    NPM_CONFIG_UPDATE_NOTIFIER=false \
    NPM_CONFIG_FUND=false \
    NODE_EXTRA_CA_CERTS=/etc/ssl/certs/ca-certificates.crt \
    SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt \
    REQUESTS_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt \
    GIT_CONFIG_COUNT=1 \
    GIT_CONFIG_KEY_0=safe.directory \
    GIT_CONFIG_VALUE_0=*

# Pacotes do Debian sem versão exata (mesma razão do DL3018 em quality/security/config/hadolint.yaml: o mirror remove
# versões antigas e o pin quebraria rebuilds); a base é fixada pela tag. perl + libs = Nikto; python3-venv = Semgrep.
# hadolint ignore=DL3008
RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl git jq unzip perl libnet-ssleay-perl libio-socket-ssl-perl libxml-writer-perl \
      python3 python3-venv \
 && rm -rf /var/lib/apt/lists/*

COPY --from=maven /opt/java/openjdk /opt/java/openjdk
COPY --from=maven /usr/share/maven /usr/share/maven
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker-cli /usr/local/libexec/docker/cli-plugins/ /usr/local/libexec/docker/cli-plugins/
COPY --from=hadolint /bin/hadolint /opt/olympus-tools/bin/hadolint
COPY --from=shellcheck /bin/shellcheck /opt/olympus-tools/bin/shellcheck
COPY --from=kube-linter /kube-linter /opt/olympus-tools/bin/kube-linter
COPY --from=syft /syft /opt/olympus-tools/bin/syft

# CA extra opcional (proxy corporativo com inspeção TLS, ex.: Zscaler): arquivos quality/runner/certs/*.crt (gitignored)
# entram no bundle do sistema (curl, git, pip, Node via NODE_EXTRA_CA_CERTS, binários Go) e no truststore do JDK
# (Maven). "changeit" é a senha padrão pública do cacerts do JDK, não um segredo.
COPY certs/ /usr/local/share/ca-certificates/olympus-extra/
RUN update-ca-certificates \
 && for c in /usr/local/share/ca-certificates/olympus-extra/*.crt; do \
      if test -f "$c"; then \
        keytool -importcert -noprompt -cacerts -storepass changeit -alias "olympus-extra-$(basename "$c" .crt)" -file "$c"; \
      fi; \
    done

# O nikto.conf gerado desliga a consulta de versão/telemetria (VERSION_API) e o cache que ela grava em program/
# (somente leitura em execução).
RUN set -eux; \
    arch="${TARGETARCH:-$(dpkg --print-architecture)}"; \
    case "$arch" in \
      amd64) gl_arch=x64 ;; \
      arm64) gl_arch=arm64 ;; \
      *) echo "arquitetura não suportada: $arch (use linux/amd64 ou linux/arm64)" >&2; exit 1 ;; \
    esac; \
    tmp=$(mktemp -d); \
    fetch() { curl -fsSL --retry 3 -o "$2" "$1"; }; \
    verify() { echo "$1  $2" | sha256sum -c -; }; \
    sum_of() { awk -v f="$2" '$2 == f || $2 == "*" f { print $1 }' "$1"; }; \
    mkdir -p /opt/olympus-tools/bin /opt/olympus-tools/semgrep-rules /opt/olympus-tools/nikto; \
    \
    gl_url="https://github.com/gitleaks/gitleaks/releases/download/v${GITLEAKS_VERSION}"; \
    gl_file="gitleaks_${GITLEAKS_VERSION}_linux_${gl_arch}.tar.gz"; \
    fetch "$gl_url/$gl_file" "$tmp/$gl_file"; \
    fetch "$gl_url/gitleaks_${GITLEAKS_VERSION}_checksums.txt" "$tmp/gitleaks.sums"; \
    verify "$(sum_of "$tmp/gitleaks.sums" "$gl_file")" "$tmp/$gl_file"; \
    tar -xzf "$tmp/$gl_file" -C /opt/olympus-tools/bin gitleaks; \
    \
    nu_url="https://github.com/projectdiscovery/nuclei/releases/download/v${NUCLEI_VERSION}"; \
    nu_file="nuclei_${NUCLEI_VERSION}_linux_${arch}.zip"; \
    fetch "$nu_url/$nu_file" "$tmp/$nu_file"; \
    fetch "$nu_url/nuclei_${NUCLEI_VERSION}_checksums.txt" "$tmp/nuclei.sums"; \
    verify "$(sum_of "$tmp/nuclei.sums" "$nu_file")" "$tmp/$nu_file"; \
    unzip -q -o "$tmp/$nu_file" nuclei -d /opt/olympus-tools/bin; \
    \
    osv_url="https://github.com/google/osv-scanner/releases/download/v${OSV_SCANNER_VERSION}"; \
    osv_file="osv-scanner_linux_${arch}"; \
    fetch "$osv_url/$osv_file" "$tmp/$osv_file"; \
    fetch "$osv_url/osv-scanner_SHA256SUMS" "$tmp/osv.sums"; \
    verify "$(sum_of "$tmp/osv.sums" "$osv_file")" "$tmp/$osv_file"; \
    install -m 0755 "$tmp/$osv_file" /opt/olympus-tools/bin/osv-scanner; \
    \
    k8s_url="https://dl.k8s.io/release/v${KUBECTL_VERSION}/bin/linux/${arch}/kubectl"; \
    fetch "$k8s_url" "$tmp/kubectl"; \
    fetch "$k8s_url.sha256" "$tmp/kubectl.sha256"; \
    verify "$(tr -d '[:space:]' <"$tmp/kubectl.sha256")" "$tmp/kubectl"; \
    install -m 0755 "$tmp/kubectl" /usr/local/bin/kubectl; \
    \
    fetch "https://github.com/semgrep/semgrep-rules/archive/${SEMGREP_RULES_REF}.tar.gz" "$tmp/semgrep-rules.tar.gz"; \
    verify "$SEMGREP_RULES_SHA256" "$tmp/semgrep-rules.tar.gz"; \
    tar -xzf "$tmp/semgrep-rules.tar.gz" -C /opt/olympus-tools/semgrep-rules --strip-components=1; \
    \
    fetch "https://github.com/sullo/nikto/archive/refs/tags/${NIKTO_VERSION}.tar.gz" "$tmp/nikto.tar.gz"; \
    verify "$NIKTO_ARCHIVE_SHA256" "$tmp/nikto.tar.gz"; \
    tar -xzf "$tmp/nikto.tar.gz" -C /opt/olympus-tools/nikto --strip-components=1; \
    sed -e 's/^VERSION_API=.*/VERSION_API=/' -e 's/^UPDATES=.*/UPDATES=no/' \
      /opt/olympus-tools/nikto/program/nikto.conf.default >/opt/olympus-tools/nikto/program/nikto.conf; \
    \
    rm -rf "$tmp"

RUN python3 -m venv /opt/olympus-tools/pytools \
 && /opt/olympus-tools/pytools/bin/pip install --no-cache-dir --disable-pip-version-check "semgrep==${SEMGREP_VERSION}"

# Usuário fixo da imagem (não-root). Em execução, run.sh usa o UID/GID do hospedeiro (arquivos gerados no repositório
# pertencem a você): por isso HOME e os diretórios de cache são 1777 — um volume nomeado novo herda o dono e o modo do
# diretório da imagem em que é montado. O smoke de versões roda com HOME temporário para não deixar arquivos de root
# em /home/runner.
RUN groupadd --system --gid 10001 runner \
 && useradd --system --uid 10001 --gid runner --home-dir /home/runner --no-create-home --shell /bin/bash runner \
 && mkdir -p /home/runner/.m2 /home/runner/.npm \
      /opt/olympus-tools/home /opt/olympus-tools/osv-db /opt/olympus-tools/nuclei-templates \
 && chmod 1777 /home/runner /home/runner/.m2 /home/runner/.npm \
      /opt/olympus-tools/home /opt/olympus-tools/osv-db /opt/olympus-tools/nuclei-templates \
 && export HOME=/tmp/version-check SEMGREP_ENABLE_VERSION_CHECK=0 \
 && java -version && mvn -v && node -v && npm -v && docker --version && docker compose version \
 && kubectl version --client && gitleaks version && hadolint --version && shellcheck --version \
 && kube-linter version && syft version && osv-scanner --version && nuclei -version -duc && semgrep --version \
 && perl /opt/olympus-tools/nikto/program/nikto.pl -Version \
 && rm -rf /tmp/version-check /tmp/hsperfdata_*

USER 10001:10001
WORKDIR /home/runner
HEALTHCHECK NONE
CMD ["bash"]
