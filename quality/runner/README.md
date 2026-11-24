# `quality/runner/` — bateria de qualidade e segurança sem instalar nada (só Docker)

Imagem Docker com **todas** as ferramentas da [bateria](../battery/README.md) e dos scripts de `quality/` (JDK 21 + Maven,
Node 22, Docker CLI + Compose, gitleaks, Semgrep + regras, hadolint, ShellCheck, kube-linter, kubectl, syft, osv-scanner,
Nuclei, Nikto) e um wrapper, [`run.sh`](run.sh), que a executa montando o seu repositório. Funciona igual num Mac Intel
antigo sem Homebrew, num Mac Apple Silicon e no Linux (imagem multi-arch `linux/amd64` + `linux/arm64`).

## Por quê

- A bateria completa precisa de ~15 ferramentas em versões específicas. Instalar tudo no hospedeiro é lento, diverge entre
  máquinas e nem sempre é possível (Mac Intel antigo sem Homebrew, máquina corporativa restrita).
- Tudo é fixado em [`quality/versions.env`](../versions.env) (nunca `latest`) e os downloads são verificados por sha256:
  dois desenvolvedores rodando o runner obtêm o mesmo resultado.
- O que já roda em containers (ZAP, Trivy, Dependency-Check, scanner do SonarQube, a própria stack) continua rodando em
  containers **irmãos**, criados pelo runner por meio do daemon do hospedeiro.

## Pré-requisito único

Docker com o plugin Compose v2: **Docker Desktop** (macOS Intel ou Apple Silicon), **Docker Engine** + `docker-compose-plugin`
(Linux) ou **Docker Desktop com WSL2** (Windows, executando o `run.sh` dentro da distro WSL). Mais nada: nem Java, nem Node,
nem Homebrew.

## Início rápido (3 comandos)

```bash
quality/runner/run.sh env-init   # cria os .env que faltam a partir dos .example (nunca sobrescreve)
quality/runner/run.sh build      # 1ª vez: alguns minutos; depois fica em cache
quality/runner/run.sh all        # stack + SonarQube + bateria completa -> relatório HTML
```

No fim, o `all` imprime o caminho do relatório:
`quality/reports/battery/olympus-quality-security-report-v1.html`.

> Antes do primeiro `all`, revise os `.env` criados pelo `env-init`: eles trazem senhas de **desenvolvimento** públicas
> (`SONAR_ADMIN_PASSWORD`, credenciais de scan em `quality/security/runtime/.env`). As credenciais de scan são lidas só
> desse arquivo (gitignored) ou do seu ambiente e nunca são impressas nem gravadas.

## Como funciona

```mermaid
flowchart LR
  subgraph host["Hospedeiro (macOS / Linux / WSL2)"]
    W["quality/runner/run.sh"]
    D[("daemon Docker<br/>/var/run/docker.sock")]
    REPO[["repositório<br/>(mesmo caminho absoluto)"]]
  end
  subgraph runner["container quality-runner (rede própria)"]
    B["bateria / scripts de quality/<br/>mvn · npm · semgrep · gitleaks · …"]
  end
  subgraph siblings["containers irmãos (criados via socket)"]
    ST["stack Olympus<br/>:3000 / :8088 (olympus-net)"]
    SQ["SonarQube<br/>(rede olympus-sonar)"]
    TL["ZAP · Trivy · Dependency-Check<br/>sonar-scanner"]
  end
  W -- "docker compose run" --> runner
  REPO <-- "bind mount rw" --> runner
  B -- "docker.sock" --> D
  D --> ST & SQ & TL
  B -- "host.docker.internal" --> ST
  B -- "sonarqube:9000" --> SQ
  TL -. "mesmo caminho do repo" .-> REPO
```

- **Docker-outside-of-Docker:** os scripts fazem `docker run -v "$ROOT:..."` e `docker compose up`; quem resolve esses caminhos
  é o daemon **no hospedeiro**. Por isso o repositório é montado no **mesmo caminho absoluto** dentro do runner e o `TMPDIR` fica
  em `.tmp/quality-runner/tmp` (um `mktemp` passado a outro container existe também no hospedeiro).
- **Identidade:** o container roda com o seu UID/GID (arquivos gerados no repositório continuam seus) mais o grupo do socket.
  Se esse UID não consegue usar o socket ou gravar no repositório (Docker rootless, Podman, alguns Docker Desktop), o wrapper
  detecta e usa root **dentro** do container com [`docker-compose.root.yml`](docker-compose.root.yml). A detecção roda uma vez e
  fica em cache em `.tmp/quality-runner/`; force com `QUALITY_RUNNER_USER=host|root`.
- **`node_modules` do Linux** fica num volume nomeado sobre `frontend/node_modules`: binários nativos (esbuild, rollup) do runner
  não se misturam com os do seu macOS. O `npm ci` roda sozinho quando o `package-lock.json` muda.

## Subcomandos

| Subcomando | O que faz |
| --- | --- |
| `env-init` | Copia `.env.example` → `.env` na raiz, em `quality/sonarqube/` e em `quality/security/runtime/` — só os que faltam |
| `build [--no-cache]` | Constrói `olympus/quality-runner:local` com as versões de `versions.env` (automático na 1ª execução) |
| `all [args]` | Sobe a stack raiz e o SonarQube (+ bootstrap), espera a saúde e roda a bateria completa; `args` vão para a bateria |
| `battery [args]` | Só a bateria: `node quality/battery/run.mjs [args]` |
| `verify [args]` | `scripts/verify.sh` (mesmos passos do job `fast` do CI) |
| `security [args]` | `quality/security/build-time.sh [args]` (ex.: `--heavy`, `--only semgrep,iac`) |
| `runtime [args]` | `quality/security/runtime/run.sh [args]` (stack no ar; ex.: `--full`) |
| `sonar [args]` | Sobe + bootstrap do SonarQube e roda `quality/sonarqube/analyze.sh [args]` |
| `lint-shell` | `scripts/lint-shell.sh` (ShellCheck + `bash -n`) |
| `stack-up` / `stack-down` | `docker compose up -d --build` (e espera a saúde) / `down` da stack raiz — `down` mantém os volumes de dados |
| `shell` | Bash interativo no runner |
| `exec <cmd...>` | Qualquer comando no runner (ex.: `exec mvn -v`) |
| `config [--compose]` | Mostra identidade, socket, URLs, módulos e arquivos compose; `--compose` imprime o compose resolvido sem segredos |
| `clean [--image]` | Remove `.tmp/quality-runner/` e os volumes `olympus-quality-runner-*`; `--image` remove a imagem. Não toca na stack, no SonarQube nem nos relatórios |

## Passando argumentos para a bateria

Tudo depois de `battery`/`all` vai direto para [`quality/battery/run.mjs`](../battery/run.mjs):

```bash
quality/runner/run.sh all --label v2 --compare v1                  # nova rodada comparada à anterior
quality/runner/run.sh battery --label v2 --only java-tests,rt-headers
quality/runner/run.sh battery --skip-modules --skip-runtime
quality/runner/run.sh battery --modules vibe=../olympus-vibemanager
NVD_API_KEY=... quality/runner/run.sh security --heavy              # variável repassada, nunca gravada
```

Variáveis repassadas do seu ambiente ao runner (somente se definidas): `NVD_API_KEY`, `SONAR_TOKEN`, `OLYMPUS_SCAN_USER`,
`OLYMPUS_SCAN_PASSWORD`, `OLYMPUS_SCAN_TENANT`, `SEVERITY`, `GITLEAKS_MODE`, `GITLEAKS_LOG_OPTS`, `IAC_SKIP_TRIVY`,
`OLYMPUS_SECURITY_HEAVY`, `OLYMPUS_SECURITY_SCAN`, `BATTERY_MODULES`, `BATTERY_JAVA_ROOT`, `MAVEN_ARGS`, `SKIP_SECURITY`,
`SKIP_FRONTEND`, `NPM_AUDIT_INCLUDE_DEV`, `NO_COLOR`.

## Onde ficam os relatórios

No próprio repositório, como na execução nativa: `quality/reports/` (gitignored).

- Bateria: `quality/reports/battery/olympus-quality-security-report-<label>.html` (+ `quality/reports/battery/<label>/`).
- Scanners build-time e runtime: `quality/reports/<ferramenta>/` e `quality/reports/runtime/`.
- SonarQube: a interface em `http://localhost:${SONAR_HOST_PORT}` (ex.: `9001`), no hospedeiro.

## Redes e URLs

| Destino | Como o runner alcança | Por quê |
| --- | --- | --- |
| Stack (frontend/gateway) | `http://host.docker.internal:${OLYMPUS_HTTP_PORT:-3000}` e `:${OLYMPUS_GATEWAY_PORT:-8088}` | O runner fica **fora** da `olympus-net`: não enxerga serviços internos e o `containers.sh` não o confunde com a stack (ele reprova qualquer container da stack com docker.sock) |
| SonarQube | `http://sonarqube:9000` pela rede `olympus-sonar` quando ela existe; senão `host.docker.internal:${SONAR_HOST_PORT}` | O SonarQube publica só em `127.0.0.1` do hospedeiro, que o `host-gateway` do Linux não alcança |
| Containers irmãos (ZAP, Nuclei, …) | Como já fazem nos scripts: `olympus-net`/`host.docker.internal` | Inalterado |

`host.docker.internal` é nativo no Docker Desktop e, no Linux, vem de `extra_hosts: host-gateway`. As portas são lidas de `.env`
(raiz) e `quality/sonarqube/.env`; para outro alvo use `QUALITY_RUNNER_FRONTEND_URL` / `QUALITY_RUNNER_GATEWAY_URL` (os scans
ativos continuam restritos a alvos locais pelo `runtime/run.sh`).

## Módulos (`../olympus-*`)

Repositórios irmãos `../olympus-*` com `docker-compose.yml` são montados **somente leitura** no mesmo caminho (a bateria os copia
para `.tmp/`). Escolha outros com `QUALITY_RUNNER_MODULES=caminho1,caminho2`, desligue com `QUALITY_RUNNER_MODULES=none`; caminhos
de `--modules nome=caminho` e `BATTERY_MODULES` também são montados.

## Caches e limpeza

| Volume | Conteúdo |
| --- | --- |
| `olympus-quality-runner-m2` | repositório Maven (`~/.m2`) |
| `olympus-quality-runner-npm` | cache do npm |
| `olympus-quality-runner-frontend-node-modules` | `frontend/node_modules` do Linux |
| `olympus-quality-runner-home` | `HOME` do runner (config do Docker CLI, caches diversos) |
| `olympus-quality-runner-tools-home`, `-osv-db`, `-nuclei-templates` | `HOME` do Semgrep, banco do OSV e templates do Nuclei |

`quality/runner/run.sh clean` apaga esses volumes e `.tmp/quality-runner/`; `clean --image` também remove a imagem. Volumes da
stack (`olympus_*`), do SonarQube e do Trivy/Dependency-Check não são tocados.

Na primeira execução sem `frontend/node_modules` no hospedeiro, o Docker cria ali um diretório **vazio** (ponto de montagem do
volume). É inofensivo (gitignored) e o `clean` o remove se continuar vazio.

## Atualizando versões

1. Edite [`quality/versions.env`](../versions.env) (bloco "Quality runner" e as imagens já existentes que ele reaproveita:
   `MAVEN_IMAGE`, `HADOLINT_IMAGE`, `SHELLCHECK_IMAGE`, `KUBE_LINTER_IMAGE`, `SYFT_IMAGE`; as tags de `GITLEAKS_IMAGE`,
   `NUCLEI_IMAGE`, `SEMGREP_IMAGE` e `NIKTO_IMAGE` definem a versão dos downloads).
2. Para `SEMGREP_RULES_REF` (commit do branch `release` de semgrep/semgrep-rules) e para o Nikto, recalcule o sha256 do tarball:
   `curl -fsSL https://github.com/semgrep/semgrep-rules/archive/<commit>.tar.gz | shasum -a 256`.
3. Alinhe os defaults dos `ARG` no [`Dockerfile`](Dockerfile) — o `run.sh build` avisa quando divergem — e rode
   `quality/runner/run.sh build`.

## Proxy corporativo e CA própria

- Inspeção TLS (ex.: Zscaler): coloque o certificado da CA em `quality/runner/certs/*.crt` (gitignored) e rode `build`; ele entra
  no bundle do sistema e no truststore do JDK.
- Montagens extras (ex.: `~/.m2/settings.xml` com mirror/proxy): crie `quality/runner/docker-compose.local.yml` (gitignored),
  incluído automaticamente:

  ```yaml
  services:
    quality-runner:
      volumes:
        - ~/.m2/settings.xml:/home/runner/.m2/settings.xml:ro
  ```

## Segurança: `docker.sock` (risco e mitigações)

Montar o socket do Docker equivale a dar **root no hospedeiro** a quem controla o runner: qualquer processo nele pode criar um
container privilegiado. É o preço do Docker-outside-of-Docker, necessário para orquestrar stack, SonarQube e scanners.

- Use somente na **sua** máquina de desenvolvimento, com o **seu** repositório; nunca em servidor compartilhado nem com código
  não confiável.
- Mitigações no [`docker-compose.yml`](docker-compose.yml): nenhuma porta publicada, sem `privileged`, root filesystem somente
  leitura, `cap_drop: [ALL]`, `no-new-privileges`, UID do hospedeiro sempre que possível, `init`, fora da `olympus-net`.
- Exceção **restrita a este compose**: [`quality/security/scan-iac.sh`](../security/scan-iac.sh) não o avalia (lista
  `COMPOSE_SETS`, com comentário) e a política de Compose da stack do Olympus continua proibindo `docker.sock`, `privileged` e a
  porta 8080. O CI não usa o runner.

## Limitações conhecidas

- **EDR/CrowdStrike:** se o antivírus corporativo bloquear o socket do Docker, o daemon ou uma imagem (ex.: `aquasec/trivy`
  encerrado com SIGKILL/137), o runner não contorna: a bateria marca a verificação como `BLOCKED` (ignorada por decisão do
  usuário) e o relatório traz o comando para rodar à mão. O check `trivy` da bateria continua `BLOCKED` por padrão.
- **Desempenho no macOS:** bind mounts no Docker Desktop são mais lentos que o disco nativo (Maven/npm sentem mais). Os caches
  em volumes nomeados mitigam; use o VirtioFS (padrão nas versões recentes) e reserve memória suficiente (≥ 8 GB) para stack +
  SonarQube + bateria.
- **Linux:** o SonarQube exige `vm.max_map_count >= 262144` (o wrapper avisa); um firewall (ufw) pode bloquear o
  `host-gateway` → portas 3000/8088.
- **Windows:** apenas via WSL2, com o repositório no filesystem da distro (não em `/mnt/c`).
- **Daemon remoto** (`DOCKER_HOST=tcp://`/`ssh://`): não suportado — os caminhos do repositório precisam existir no host do daemon.
- Templates do Nuclei e regras dinâmicas continuam sendo baixados pela bateria na hora (comportamento existente).

## Validação de mudanças nesta pasta

```bash
bash -n quality/runner/run.sh && shellcheck -x quality/runner/run.sh
hadolint --config quality/security/config/hadolint.yaml quality/runner/Dockerfile
quality/runner/run.sh config --compose          # compose resolvido, sem segredos
quality/runner/run.sh build && quality/runner/run.sh exec semgrep --version
quality/runner/run.sh battery --only shellcheck,platform-hadolint --skip-modules --skip-runtime
```
