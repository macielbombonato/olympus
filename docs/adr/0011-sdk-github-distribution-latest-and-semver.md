# ADR 0011 — Distribuição do `olympus-module-sdk` via GitHub (`latest` + SemVer)

- Status: aceito
- Atualiza e substitui a seção "3. Distribution" da [ADR 0009](0009-module-sdk-db-per-module-tenant-isolation.md).

## Contexto

Na versão anterior (ADR 0009), os módulos independentes consumiam `olympus-module-sdk` por meio de um contexto adicional do Docker BuildKit (`OLYMPUS_SDK_DIR`, apontando para um checkout local do repositório `olympus`) ou via `mvn install` manual na máquina do desenvolvedor. Esse modelo quebrava o princípio de repositórios verdadeiramente independentes (ADR 0008):

1. Qualquer desenvolvedor ou pipeline de CI de um módulo precisava clonar o repositório `olympus` inteiro ao lado do módulo apenas para compilar a imagem Docker.
2. Não havia uma versão padrão sempre alinhada ao último commit da `main`, nem histórico imutável publicado automaticamente.
3. Módulos diferentes podiam rodar com cópias locais desatualizadas do SDK sem rastreabilidade.

Precisamos de distribuição remota nativa no GitHub em que:
- Todo commit na `main` gere e publique automaticamente o SDK.
- A referência primária e padrão no template de módulos seja `latest` (quem não fixar versão recebe sempre o build mais recente da `main`).
- Versões imutáveis numeradas em SemVer (derivadas de Conventional Commits) também sejam publicadas a cada commit para quem quiser fixar versão em produção.

## Alternativas avaliadas

| Opção | Como funciona | Prós | Contras / Limitações reais | Decisão |
| --- | --- | --- | --- | --- |
| **1. GitHub Packages (Maven) com versão literal `latest` republicada + versões SemVer `X.Y.Z` + GitHub Releases** | Workflow `publish-sdk.yml` calcula SemVer (`feat`→minor, `fix`→patch, `!`/`BREAKING`→major), publica `X.Y.Z` + tag `sdk-vX.Y.Z`, apaga `latest` anterior via Packages API e republica `latest` + release `sdk-latest`. | Consumo 100% nativo pelo `<repository>` Maven; `latest` funciona como versão comum sem depender do metaversion quebrado `LATEST` do Maven; módulos continuam com builds reprodutíveis se fixarem `X.Y.Z`; funciona para repositórios públicos e privados. | GitHub Packages exige token autenticado (`read:packages`) **mesmo quando o repositório/pacote é público**; deletar a versão `latest` anterior antes de reenviar exige permissão de exclusão (`packages: write` / PAT `delete:packages`); o desenvolvedor e o `Dockerfile` precisam limpar `~/.m2/.../olympus-module-sdk/latest` para não ficar em cache local antigo. | **Escolhida** |
| **2. Metaversion `LATEST` do Maven / `RELEASE`** | Módulos colocam `<version>LATEST</version>` no `pom.xml`. | Nenhuma republicação de tag móvel. | Maven 3/4 descontinuou `LATEST`/`RELEASE` para dependências comuns (`<dependency>`); resolução falha ou trava em cache inconsistente entre versões do Maven. | Rejeitada |
| **3. Versão Maven `1.0.0-SNAPSHOT` contínua** | Publicar apenas `-SNAPSHOT` no GitHub Packages. | Sobrescrita permitida sem deletar versão anterior. | Mistura snapshots em versões fixas; exige `<snapshots><enabled>true</enabled></snapshots>`; não casa diretamente com o pedido explícito de referência literal `latest`; dificulta distinguir um build de desenvolvimento de uma versão estável numerada. | Rejeitada como primária |
| **4. Branch/GitHub Pages como repositório Maven estático ou download direto de GitHub Releases** | Subir artefatos em branch `gh-pages` ou baixar JAR da Release via `curl` + `mvn install:install-file`. | Release pública de repo público não exige token para baixar `curl`. | Repo privado ainda exige token; `gh-pages` polui o repositório Git com binários a cada commit; quebra resolução transitiva automática de dependências do `pom.xml` do SDK sem fluxo Maven nativo. | Rejeitada (GitHub Releases mantido como espelho complementar e auditoria) |
| **5. Cópia fixa / BuildKit `OLYMPUS_SDK_DIR`** | Copiar o código do SDK na árvore do módulo ou montar o repo `olympus` no `docker build`. | Zero token de rede. | Acoplamento físico ao checkout local de `olympus`; inviável para CI independente de módulos. | Rejeitada (mantida apenas `mvn -o` local via `.tmp/m2` para desenvolvimento offline) |

## Decisão

### 1. Publicação automatizada no `push` para `main`

O workflow `.github/workflows/publish-sdk.yml` (usando `.github/scripts/sdk-release.sh`) executa a cada commit na `main` (e sob demanda via `workflow_dispatch`):

1. Executa `mvn -B -f platform/olympus-module-sdk/pom.xml verify` (incluindo o gate JaCoCo de 90% de linhas e 80% de branches).
2. Calcula o próximo SemVer a partir da última tag `sdk-v*` (ou da versão base do `pom.xml`, inicialmente `1.0.0`):
   - `BREAKING CHANGE:` no corpo ou `<tipo>!:` no título → incrementa **major** (`X+1.0.0`);
   - `feat:` ou `feat(escopo):` → incrementa **minor** (`X.Y+1.0`);
   - demais commits (`fix`, `chore`, `docs`, `refactor`, etc.) → incrementa **patch** (`X.Y.Z+1`).
3. Atualiza o `<version>` apenas em memória/workspace de CI (sem commit de volta na `main`, evitando loops de CI e conflitos com proteção de branch e com o módulo `coverage/` do reactor) e executa `mvn deploy` para publicar a versão imutável `X.Y.Z` no GitHub Packages (`https://maven.pkg.github.com/macielbombonato/olympus`).
4. Cria a tag Git `sdk-vX.Y.Z` e a GitHub Release `sdk-vX.Y.Z` com o `.jar` e `.pom` anexados.
5. Remove a versão `latest` anterior no GitHub Packages via GitHub REST API (`DELETE /user/packages/maven/net.bombonato.olympus.olympus-module-sdk/versions/{id}` ou `/orgs/...`) — contornando a limitação `409 Conflict` de imutabilidade do registry — e publica `<version>latest</version>` no GitHub Packages + release móvel `sdk-latest`.

> **Permissão no GitHub:** Configure no repositório o secret opcional `SDK_PUBLISH_TOKEN` (classic PAT com escopos `write:packages`, `read:packages`, `delete:packages` e `repo` se privado) caso o `GITHUB_TOKEN` padrão não possua autorização para apagar versões antigas de pacote em conta pessoal.

### 2. Consumo padrão nos módulos (`olympus.sdk.version=latest`)

No `templates/module/pom.xml` (e em todo módulo gerado por `scripts/new-module.sh`):

- A propriedade `<olympus.sdk.version>latest</olympus.sdk.version>` (sobrescrevível via `-Dolympus.sdk.version=1.2.3`) define a versão padrão consumida por `<dependency>`.
- O repositório Maven `github` (`https://maven.pkg.github.com/${olympus.sdk.repo}`, padrão `macielbombonato/olympus`) é declarado no `pom.xml`.
- **Cache local do `latest`:** como o Maven não baixa novamente uma versão não-SNAPSHOT já existente no `~/.m2/repository`, o `Dockerfile` e o workflow `.github/workflows/module-ci.yml` do template executam `rm -rf ~/.m2/repository/net/bombonato/olympus/olympus-module-sdk/latest` antes do build sempre que `OLYMPUS_SDK_VERSION=latest`.

### 3. Credenciais sem vazamento de segredos

Porque o GitHub Packages exige autenticação até para leitura de pacotes públicos:

- **Máquina do desenvolvedor:** cria-se um PAT com `read:packages` (e `repo` caso o repositório `olympus` seja privado) configurado em `~/.m2/settings.xml` (server id `github`) ou nas variáveis `GITHUB_ACTOR` + `GITHUB_TOKEN`.
- **Docker Build (`Dockerfile` / `docker-compose.yml`):** credenciais entram **exclusivamente** via BuildKit secrets (`--mount=type=secret,id=maven_settings` ou `id=github_actor` + `id=github_token`), gerando um `settings.xml` temporário dentro do `RUN` e nunca persistindo `ARG` ou `ENV` com tokens nas camadas da imagem.
- **GitHub Actions do módulo:** `actions/setup-java@v4` configura o `server-id: github` usando `${{ secrets.OLYMPUS_PACKAGES_TOKEN || github.token }}` (em repositório diferente de `olympus` ou privado, é obrigatório definir o secret `OLYMPUS_PACKAGES_TOKEN` com `read:packages`).
- **Desenvolvimento local offline / sem GitHub:** pode-se rodar `mvn -f platform/olympus-module-sdk/pom.xml -Drevision=latest install` ou instalar localmente no `.m2` e compilar o módulo com `mvn -o`.

## Consequências

- Módulos tornam-se **100% desacoplados** de uma cópia física do repositório `olympus`.
- Quem deseja sempre a borda da plataforma mantém `olympus.sdk.version=latest`; quem deseja estabilidade de produção fixa `olympus.sdk.version=1.2.0` (ou passa `--build-arg OLYMPUS_SDK_VERSION=1.2.0`).
- Todos os desenvolvedores e pipelines de módulos precisam de um token `read:packages` configurado (documentado em [docs/sdk.md](../sdk.md) e [docs/module-authoring.md](../module-authoring.md)).
- Os módulos legados pré-existentes (`olympus-vibemanager`, `olympus-billing`) podem migrar seguindo o roteiro de atualização do `pom.xml` e `Dockerfile` em [docs/module-authoring.md](../module-authoring.md#migracao-de-modulos-existentes).
