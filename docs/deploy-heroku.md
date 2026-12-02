# Deploy do Olympus no Heroku

Guia completo para colocar a plataforma Olympus (auth, registry, core, gateway e frontend) no ar no **Heroku**, com
o passo a passo **clique a clique no Dashboard** ([dashboard.heroku.com](https://dashboard.heroku.com)) e o equivalente
na **Heroku CLI**. Módulos externos: [`deploy-heroku-modules.md`](deploy-heroku-modules.md).

> **Veredito: viável com ressalvas.** Funciona com 5 apps Heroku (um por serviço) + 3 Heroku Postgres, mas os serviços
> internos ficam com URL pública (protegidos por chave interna e JWT, não por rede), o disco é efêmero (uploads somem a
> cada restart) e o custo recomendado (≈ US$ 160/mês) é bem maior que a [VM única no GCP](deploy-gcp-docker.md)
> (≈ US$ 35–60/mês). Leia a [seção 6](#6-quando-o-heroku-vale-a-pena) antes de decidir.

## Sumário

1. [Arquitetura no Heroku](#1-arquitetura-no-heroku)
2. [O que foi adaptado no código (e por que compose/k8s continuam iguais)](#2-o-que-foi-adaptado-no-código)
3. [Segurança: serviços internos com URL pública](#3-segurança-serviços-internos-com-url-pública)
4. [Banco de dados (Heroku Postgres)](#4-banco-de-dados-heroku-postgres)
5. [Disco efêmero: o que funciona e o que não funciona](#5-disco-efêmero-o-que-funciona-e-o-que-não-funciona)
6. [Dynos, memória, boot timeout e custo](#6-dynos-memória-boot-timeout-e-custo)
7. [Visão geral do passo a passo](#7-visão-geral-do-passo-a-passo)
8. [Passo a passo completo (Dashboard + CLI)](#8-passo-a-passo-completo-dashboard--cli)
9. [Automação opcional: `scripts/heroku/olympus-heroku.sh`](#9-automação-opcional-scriptsherokuolympus-herokush)
10. [Operação: atualizar, rollback, escalar, logs, remover](#10-operação-atualizar-rollback-escalar-logs-remover)
11. [Troubleshooting](#11-troubleshooting)
12. [O que não foi verificado e referências](#12-o-que-não-foi-verificado-e-referências)

---

## 1. Arquitetura no Heroku

O Heroku roda **um processo `web` por app**, que recebe tráfego HTTP do roteador em `$PORT`. Como o Olympus tem 5
processos web (4 JVMs Spring Boot + nginx), o desenho natural é **um app Heroku por serviço**, cada um com a imagem
Docker que já existe (`docker/service.Dockerfile` com `--build-arg SERVICE=...` e `frontend/Dockerfile`).

```mermaid
flowchart LR
  U[Navegador] -->|HTTPS| R1((Roteador<br/>Heroku))
  R1 --> W["app &lt;prefixo&gt;-web<br/>nginx (frontend)"]
  W -->|"HTTPS /api/** (Host = gateway)"| R2((Roteador))
  R2 --> G["app &lt;prefixo&gt;-gateway<br/>Spring Cloud Gateway"]
  G -->|HTTPS| R3((Roteador))
  R3 --> A["app &lt;prefixo&gt;-auth"]
  R3 --> RG["app &lt;prefixo&gt;-registry"]
  R3 --> C["app &lt;prefixo&gt;-core"]
  R3 --> M["app &lt;prefixo&gt;-mod-xxx<br/>(módulos)"]
  A --- PA[(Heroku Postgres<br/>auth)]
  RG --- PR[(Heroku Postgres<br/>registry)]
  C --- PC[(Heroku Postgres<br/>core)]
  M --- PM[(Postgres do módulo)]
```

Pontos que mudam em relação ao Docker Compose / Kubernetes:

| Tema | Docker Compose / GKE | Heroku (Common Runtime) |
| --- | --- | --- |
| Rede entre serviços | Rede privada (`olympus-net` / Service do cluster) | **Não existe rede privada**: cada app fala com o outro por `https://<app>.herokuapp.com` |
| Portas | Fixas (8080–8083) | Dinâmica: `$PORT` injetada pelo Heroku |
| Banco | Postgres com 3 bancos (`olympus_auth/registry/core`) | 1 add-on Heroku Postgres por serviço (`DATABASE_URL`) |
| Disco | Volumes `files` e `backups` | Disco efêmero (apagado a cada restart/deploy) |
| TLS | Caddy / Ingress | Roteador Heroku (`*.herokuapp.com`) + ACM para domínio próprio |
| Health check | `readiness`/`liveness` | Só "abriu a porta em até 60 s" (boot timeout); sem probe HTTP |

### 1.1 Como publicar as imagens: Container Registry (escolhido) × `heroku.yml`

| Opção | Como funciona | Serve para o Olympus? |
| --- | --- | --- |
| **Container Registry** (`docker build` local → `docker push registry.heroku.com/<app>/web` → `heroku container:release web`) | A imagem é construída na sua máquina, igual ao Compose, e enviada ao registry do app | ✅ **Escolhida.** Reaproveita os Dockerfiles sem mudança, um `--build-arg SERVICE` diferente por app |
| `heroku.yml` + `git push heroku` (build no Heroku) | Um `heroku.yml` **na raiz do repositório** descreve o build; o Heroku constrói a cada push | ❌ Um repositório com 5 apps precisaria de 5 `heroku.yml` diferentes no mesmo lugar; o contexto de build é a pasta do Dockerfile (o `service.Dockerfile` precisa da raiz) e o Dockerfile usa recursos do BuildKit (`RUN --mount`) cujo suporte no builder do Heroku não foi confirmado |

Por isso **não há arquivos `heroku.yml`** neste repositório: o deploy é `docker build` + `docker push` +
`heroku container:release` (manual na [seção 8.7](#87-construir-e-publicar-as-imagens) ou pelo script da
[seção 9](#9-automação-opcional-scriptsherokuolympus-herokush)).

> **Geração de app:** use apps do **Common Runtime "Cedar"** (o padrão ao criar um app pelo Dashboard/CLI). A nova
> geração "Fir" (Private Spaces de nova geração) trabalha com Cloud Native Buildpacks e, até onde se sabe, não aceita
> deploy por Container Registry — **não verificado**; confira com `heroku container --help` e na documentação.

---

## 2. O que foi adaptado no código

Mudanças mínimas, todas **retrocompatíveis**: sem as variáveis do Heroku, tudo se comporta exatamente como antes.

| Mudança | Arquivo(s) | Por quê | Compose / k8s |
| --- | --- | --- | --- |
| `server.port: ${PORT:<padrão>}` | `services/*/src/main/resources/application.yml`, `templates/module/src/main/resources/application.yml` | O Heroku injeta `PORT` e exige que o processo escute nela (erro R10 se não) | `PORT` não existe lá → 8080/8081/8082/8083 como sempre. `SERVER_PORT` continua funcionando (variável de ambiente tem precedência sobre o yml) |
| `DATABASE_URL` → `DB_URL`/`DB_USERNAME`/`DB_PASSWORD` no boot | `platform/olympus-common/.../DatabaseUrlEnvironmentPostProcessor.java` (+ `META-INF/spring.factories`, teste unitário) | O add-on entrega `postgres://user:senha@host:5432/db`; o Spring espera `jdbc:postgresql://...`. A conversão a cada boot acompanha a **rotação de credenciais** do Heroku. Acrescenta `sslmode=require` | Só age se `DATABASE_URL` existir **e** `DB_URL` não estiver definido. Compose/k8s definem `DB_URL` → nada muda |
| nginx: `listen ${PORT}` | `frontend/nginx/default.conf.template`, `frontend/Dockerfile` (`ENV PORT=8080`) | Porta dinâmica | `PORT=8080` vem da imagem |
| nginx: `Host` enviado ao gateway configurável (`GATEWAY_HOST_HEADER`, padrão `$host`) | idem | O roteador do Heroku escolhe o app **pelo cabeçalho `Host`**; com `$host` a chamada voltaria para o próprio app web | Padrão `$host` = comportamento anterior |
| nginx: SNI + verificação do certificado quando `GATEWAY_URL` é `https://` | idem (`proxy_ssl_*`) | O salto web → gateway passa pela internet; sem verificação, um intermediário poderia ler tokens | Diretivas ignoradas para upstream `http://` |
| nginx: escuta IPv6 só se o kernel tiver IPv6 | `frontend/nginx/15-olympus-listen.envsh` | `listen [::]` derruba o nginx quando não há IPv6 (dynos podem não ter) | Com IPv6 (Docker/k8s) gera o mesmo `listen [::]:8080` de antes |
| Entrypoint do frontend | `frontend/nginx/olympus-entrypoint.sh` | O Heroku executa o `CMD` via `/bin/sh -c`, e o entrypoint oficial do nginx só renderiza os templates quando o 1º argumento é `nginx` | Mesmo comando final (`/docker-entrypoint.sh nginx -g 'daemon off;'`) |

Nenhum Dockerfile novo foi criado e os serviços Java não precisaram de mudança de imagem.

---

## 3. Segurança: serviços internos com URL pública

No Compose/k8s, `auth`, `registry` e `core` só são alcançáveis pela rede interna; o gateway esconde `/internal/**` e
`/actuator/**`. **No Heroku (Common Runtime) todo app web é público** em `https://<app>-xxxx.herokuapp.com`, então quem
descobrir a URL fala direto com o serviço, sem passar pelo gateway.

### 3.1 O que continua protegendo (verificado no código)

| Superfície exposta | Proteção real em cada serviço | Onde |
| --- | --- | --- |
| `/internal/**` (export/import de backup, `service-tokens`, rotas, auditoria) | Cabeçalho `X-Internal-Key` comparado em tempo constante; sem a chave → `403` | `platform/olympus-common/.../InternalKeyFilter.java` (registrado em `OlympusSecurityAutoConfiguration`) |
| `POST /gateway/routes/refresh` e `GET /gateway/routes` | Mesma chave interna | `services/gateway/.../GatewayRoutesController.java` |
| APIs de negócio (`/users`, `/files`, `/backups`…) | JWT RS256 validado pelo **próprio serviço** (JWKS do auth, emissor, expiração; tokens de serviço `svc` recusados) | `OlympusSecurityAutoConfiguration.java` |
| Segredos fracos | Com `SPRING_PROFILES_ACTIVE=prod` o boot é **recusado** se `OLYMPUS_INTERNAL_KEY`, senha do banco, senha root ou chave de criptografia estiverem vazias/padrão | `StartupGuard`/`SecretPolicy` (auth), `ProdSecretsCheck` (registry, gateway), `ProdSecretRules` (core) |
| `/actuator` | Só `health` e `info` são expostos (`management.endpoints.web.exposure.include: health,info`) | `application.yml` de cada serviço |
| Módulos | JWT validado pelo SDK (emissor + audiência) e isolamento por tenant; endpoints de backup exigem token de serviço | [`deploy-heroku-modules.md`](deploy-heroku-modules.md#4-segurança-do-módulo-público) |

### 3.2 Risco residual (declare isso a quem aprovar o deploy)

| Risco | Impacto | Mitigação |
| --- | --- | --- |
| Vazamento de `OLYMPUS_INTERNAL_KEY` | **Crítico**: com ela e a URL do auth, alguém exporta o banco de usuários (hashes) por `/internal/backup/export` e emite tokens de serviço | Chave de 256 bits (`openssl rand -hex 32`), só em Config Vars, nunca em logs/tickets; troque-a (mesmo valor nos 4 apps) se suspeitar de vazamento. Não há limite de tentativas na chave, mas força bruta de 256 bits é inviável |
| Chamadas diretas ignoram o gateway | Perdem-se os cabeçalhos de segurança do gateway (HSTS etc.) e o bloqueio de caminhos; a autorização continua nos serviços | Não divulgue as URLs internas; **não** cadastre domínio próprio nos apps internos (só no `web`) |
| Limite de tentativas de login: IP do cliente vem de `X-Forwarded-For` | Corrigido no código: o auth usa `server.forward-headers-strategy: native` (Tomcat `RemoteIpValve`) e só confia no XFF de proxies internos. No Heroku, o salto do gateway para o auth passa pela internet pública, então a chave do limite pode ser o IP de saída do gateway, compartilhado entre usuários. O efeito é bloqueio temporário de um usuário por terceiros, não burla do limite. Solução definitiva: Private Spaces ou um limite só por usuário | Validar no ambiente Heroku real; ver `services/auth-service/.../ClientAddress.java` |
| Tráfego entre apps passa pela internet | Interceptação | Tudo é HTTPS; o Java valida certificados por padrão e o nginx agora valida o certificado do gateway |

### 3.3 Opções para reduzir a superfície

| Opção | Esforço | Custo | Efeito |
| --- | --- | --- | --- |
| Manter Common Runtime + chave forte + URLs internas não divulgadas | Nenhum | — | Aceitável para ambiente pequeno/POC; é o que este guia configura |
| **Heroku Private Spaces + Internal Routing** | Médio (apps em um Space; serviços internos com `--internal-routing`, sem URL pública) | Alto (Private Space tem mensalidade própria, ordem de milhares de US$/mês; confira) | Recria a rede privada: só o `web` (e o gateway, se quiser) ficam públicos |
| Exigir um segredo extra em **todas** as rotas dos serviços internos (ex.: o gateway injeta um cabeçalho que auth/registry/core exigem) | Médio (código no gateway e no `olympus-common`, testes) | — | Fecha o acesso direto às APIs públicas dos serviços. **Não implementado** — recomendação para avaliar se o Heroku virar produção |
| Rodar tudo num único app/dyno | Alto (supervisor de processos, foge do desenho atual) | Menor | Elimina URLs internas, mas perde isolamento; não recomendado |

---

## 4. Banco de dados (Heroku Postgres)

### 4.1 Um add-on por serviço (regra do projeto mantida)

A [ADR 0006](adr/0006-database-per-service.md) exige **um banco por serviço** (e um por módulo, ADR 0009). No Heroku,
cada add-on Heroku Postgres é **um banco** — não dá para criar `olympus_auth`, `olympus_registry` e `olympus_core` no
mesmo add-on com `CREATE DATABASE`. Então:

| Opção | Custo (Essential-0) | Situação |
| --- | --- | --- |
| **3 add-ons** (auth, registry, core) + 1 por módulo | 3 × ≈ US$ 5 | ✅ **Recomendada.** Respeita as ADRs, o Flyway de cada serviço fica isolado e o backup da UI funciona sem mudanças |
| 1 add-on com 3 *schemas* (`?currentSchema=auth` …) | ≈ US$ 5 | ❌ Não suportado hoje: os 3 serviços usariam o mesmo banco, o Flyway e o backup não foram testados assim e a regra "um banco por serviço" seria quebrada. Exigiria decisão explícita + testes |

As migrations Flyway não usam `CREATE EXTENSION` nem `CREATE SCHEMA`, então rodam nos planos Essential (sem superusuário).

### 4.2 Planos (valores aproximados — confira em [Heroku Postgres](https://elements.heroku.com/addons/heroku-postgresql))

| Plano | Preço aprox./mês | Armazenamento | Conexões | Observação |
| --- | --- | --- | --- | --- |
| Essential-0 | ≈ US$ 5 | 1 GB | 20 | Suficiente para começar |
| Essential-1 | ≈ US$ 9 | 10 GB | 20 | Recomendado se houver auditoria volumosa |
| Essential-2 | ≈ US$ 20 | 32 GB | 40 | |
| Standard-0 | ≈ US$ 50 | 64 GB | 120 | Rollback, réplicas, métricas; produção séria |

### 4.3 `DATABASE_URL`, SSL e rotação de credenciais

- O add-on cria a Config Var `DATABASE_URL` (`postgres://usuario:senha@host:5432/banco`).
- O `DatabaseUrlEnvironmentPostProcessor` (seção 2) a converte **a cada boot** em
  `DB_URL=jdbc:postgresql://host:5432/banco?sslmode=require`, `DB_USERNAME` e `DB_PASSWORD` — os mesmos nomes usados
  em `application.yml`. **Não defina `DB_URL` no Heroku**: se definir, a conversão é desligada.
- **SSL é obrigatório** no Heroku Postgres; `sslmode=require` criptografa a conexão (sem validar a cadeia do
  certificado, que é o modo recomendado pelo Heroku para JDBC).
- Quando o Heroku troca a senha (manutenção, `heroku pg:credentials:rotate`), ele atualiza `DATABASE_URL` e reinicia
  o app; a conversão no boot pega o novo valor sozinha. Copiar `DB_URL` à mão quebraria nessa hora.

### 4.4 O core-service **não** precisa dos bancos de auth e registry

O backup/restore (`docs/backup-restore.md`, seção 3) é orquestrado pelo core **via HTTP**: ele chama
`/internal/backup/export|import` do auth e do registry com `X-Internal-Key` (`PlatformClient.java`); cada serviço lê o
**próprio** banco. Portanto **não use `heroku addons:attach`** para dar ao core acesso aos outros bancos — o core só
precisa de `OLYMPUS_AUTH_URL`, `OLYMPUS_REGISTRY_URL`, `OLYMPUS_GATEWAY_URL` e da chave interna.

### 4.5 Pool de conexões

| Plano | Limite | `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` sugerido | Por quê |
| --- | --- | --- | --- |
| Essential-0/1 | 20 | **5** | 1 dyno por serviço; sobra espaço para o dyno novo durante restart/deploy e para `heroku pg:psql` |
| Essential-2 | 40 | 10 | |
| Standard-0 | 120 | 10–20 | Mais que isso raramente ajuda num dyno de 512 MB–1 GB |

O padrão do Hikari é 10; a variável acima (relaxed binding do Spring) é lida diretamente, sem mudança de código.

### 4.6 Backup do banco

O backup da plataforma pela UI (Administração → Configurações) continua sendo o caminho principal para recriar o
ambiente (seção 5). Como camada extra, o Heroku Postgres oferece backups próprios (`heroku pg:backups:capture`,
`heroku pg:backups:schedule`); a disponibilidade e a retenção variam por plano — confira no plano escolhido.

---

## 5. Disco efêmero: o que funciona e o que não funciona

Cada dyno tem um disco local **gravável, porém efêmero**: é apagado a cada deploy, restart e no **reinício diário
automático** (todo dyno reinicia pelo menos uma vez a cada ~24 h). Não há volumes persistentes no Heroku.

O core usa dois diretórios (`application.yml`): `OLYMPUS_FILES_DIR` (arquivos enviados, `FileService`) e
`OLYMPUS_BACKUPS_DIR` (backups gerados, uploads de restore e área de trabalho, `BackupStorage`). No Heroku configure
ambos sob `/tmp` (`/tmp/olympus/files` e `/tmp/olympus/backups`): `/tmp` é gravável por qualquer usuário, então
funciona mesmo que o runtime não use o uid 1000 da imagem. (A imagem já cria `/data/files` e `/data/backups` com dono
uid 1000, e o Heroku roda containers sem root e com sistema de arquivos gravável — mas `/tmp` elimina a dependência do
uid.) Se o diretório não puder ser gravado, só o backup é desligado (`503 STORAGE_UNAVAILABLE`, `backupStorage` =
`DEGRADED` no health) e o core continua no ar.

| Funcionalidade | No Heroku | O que fazer |
| --- | --- | --- |
| **Arquivos enviados** (anexos, imagens via `core`) | ⚠️ Funcionam até o próximo restart/deploy e **depois somem** (o registro no banco continua, o arquivo não) | Evite depender de upload de arquivos no Heroku. Recomendação futura: armazenamento externo (S3/GCS) — **o código atual não tem suporte**, só disco local |
| **Gerar e baixar backup** pela UI | ✅ Funciona: o arquivo é gerado em `/tmp` e baixado pelo navegador | **Baixe na hora** e guarde fora do Heroku. A lista "Backups no servidor" é zerada a cada restart |
| **Restaurar backup** | ✅ Funciona (upload → validação → restauração no mesmo dyno), desde que não haja restart no meio | Faça tudo numa sessão. Arquivos grandes podem esbarrar nos tempos limite do roteador (seção 11) |
| Histórico de jobs de backup | Em memória (já era assim) | — |
| Mais de 1 dyno no core | ❌ O upload pode cair num dyno e a restauração em outro; jobs e tickets ficam em memória | **Mantenha o core com exatamente 1 dyno** |

Rotina recomendada: baixar um backup criptografado da UI regularmente (e antes de cada deploy), guardando arquivo e
senha num cofre. O script automático de backup para bucket da VM GCP (`scripts/gcp/backup-to-gcs.sh`) não se aplica
aqui; uma automação equivalente usaria `POST /internal/backups` com a chave interna (ver
[`backup-restore.md`](backup-restore.md#8-automação-cronjob--scripts)) a partir de uma máquina sua.

---

## 6. Dynos, memória, boot timeout e custo

### 6.1 Tamanho dos dynos e flags da JVM

| Dyno | RAM | Uso no Olympus |
| --- | --- | --- |
| Eco | 512 MB, **dorme** após 30 min sem tráfego | ❌ Não use em auth/registry/gateway: o gateway perde rotas e o primeiro acesso estoura o tempo |
| Basic | 512 MB | Frontend (nginx); mínimo viável para as JVMs |
| Standard-1X | 512 MB | auth, registry, gateway (recomendado: métricas, *preboot*, mais de 1 dyno) |
| Standard-2X | 1 GB | **core** (backup/restore em streaming, zip, criptografia) |

A imagem define `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75` (`docker/service.Dockerfile`), o que pressupõe que a JVM
enxergue o limite de memória do container. Num dyno isso não é garantido (o buildpack Java do Heroku define `-Xmx`
explicitamente pelo mesmo motivo), então **sobrescreva `JAVA_TOOL_OPTIONS`** (a Config Var tem precedência sobre o
`ENV` da imagem):

| Dyno | `JAVA_TOOL_OPTIONS` sugerido |
| --- | --- |
| 512 MB | `-Xmx256m -Xss512k -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=64m -XX:MaxDirectMemorySize=64m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError` |
| 1 GB | `-Xmx600m -Xss512k -XX:MaxMetaspaceSize=192m -XX:ReservedCodeCacheSize=96m -XX:MaxDirectMemorySize=96m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError` |

Justificativa: heap + metaspace + code cache + pilhas de threads + memória direta (Netty no gateway) precisam caber nos
512 MB; `SerialGC` e `TieredStopAtLevel=1` (só o compilador C1) reduzem memória e tempo de boot em CPU compartilhada,
ao custo de pico de desempenho (irrelevante para pouco tráfego). `SERVER_TOMCAT_THREADS_MAX=50` (auth, registry, core)
limita a memória de pilhas. `ExitOnOutOfMemoryError` faz o Heroku reiniciar o dyno em vez de deixá-lo travado.

### 6.2 Boot timeout (R10) e reinício diário

- O Heroku dá **60 s** para o processo abrir `$PORT`. O Spring Boot só abre a porta no fim do boot (depois do Flyway);
  em dyno de 512 MB com CPU compartilhada pode passar disso, principalmente no **primeiro** boot (todas as migrations).
- Mitigações (nenhuma enfraquece a segurança):
  1. As flags da tabela acima (boot mais rápido).
  2. Dyno maior para o serviço que estoura (Standard-2X).
  3. Pedir o aumento do boot timeout para até 180 s na ferramenta de limites do Heroku
     ([tools.heroku.support/limits/boot_timeout](https://tools.heroku.support/limits/boot_timeout) — confira se o link
     continua válido).
- **Não** use `SPRING_MAIN_LAZY_INITIALIZATION=true`: as verificações de segredos de produção (`StartupGuard`,
  `ProdSecretsCheck`) rodam na inicialização dos beans e deixariam de bloquear um boot inseguro.
- Reinício diário: todo dyno reinicia ~1× por dia (e a cada deploy/mudança de Config Var). Consequências: disco
  efêmero zerado (seção 5), sessões **não** são afetadas (tokens JWT + refresh no banco), o gateway recarrega as rotas
  do registry em segundos (`OLYMPUS_ROUTES_REFRESH=PT10S`).

### 6.3 Custo mensal aproximado

> **Valores aproximados, em US$, com base nos preços públicos conhecidos — confira a
> [página de preços do Heroku](https://www.heroku.com/pricing) antes de decidir.** Dynos são cobrados por segundo até o
> teto mensal.

| Item | Mínimo viável | Recomendado |
| --- | --- | --- |
| auth, registry, gateway | 3 × Basic (US$ 7) = 21 | 3 × Standard-1X (US$ 25) = 75 |
| core | Basic = 7 | Standard-2X = 50 |
| web (frontend) | Basic = 7 | Basic = 7 |
| Heroku Postgres (3) | 3 × Essential-0 (US$ 5) = 15 | 3 × Essential-1 (US$ 9) = 27 |
| Domínio próprio + ACM | ACM incluso em dynos pagos; domínio ≈ 1/mês (registro anual) | idem |
| **Total plataforma** | **≈ US$ 50/mês** | **≈ US$ 160/mês** |
| Cada módulo | + dyno (7–25) + Essential-0 (5) | + Standard-1X (25) + Essential-0/1 (5–9) |

Ressalvas do mínimo viável: 512 MB por JVM (risco de R14), sem *preboot* (alguns segundos fora do ar a cada deploy),
sem métricas de linguagem, não escala horizontalmente.

### 6.4 Quando o Heroku vale a pena

| Opção | Custo aprox. | Para quem |
| --- | --- | --- |
| [VM única no GCP com Docker Compose](deploy-gcp-docker.md) | ≈ US$ 35–60/mês (módulos inclusos) | Melhor custo; rede privada; disco persistente; exige operar uma VM |
| **Heroku** (este guia) | ≈ US$ 50 (mínimo) a 160 (recomendado) + 12–34 por módulo | Quem não quer operar servidor e aceita as ressalvas |
| [GKE](deploy-gke.md) | Maior | Escala/HA com equipe que opera Kubernetes |

**Recomendação honesta:** para o Olympus como está (vários serviços, módulos com banco próprio, uploads em disco,
backup em disco), a **VM única no GCP** continua sendo a melhor relação custo/benefício. O Heroku vale a pena para uma
demo/POC rápida, quando a organização já paga o Heroku, ou quando "zero servidor para administrar" importa mais do que
custo e do que ter os serviços internos fora da internet. Se for para produção com dados sensíveis, considere Private
Spaces (seção 3.3) ou fique na VM/GKE.

---

## 7. Visão geral do passo a passo

```mermaid
flowchart TD
  A[1. Conta + cartão + MFA] --> B[2. Heroku CLI + Docker]
  B --> C[3. Criar 5 apps<br/>stack container]
  C --> D[4. Heroku Postgres<br/>auth, registry, core]
  D --> E[5. Config Vars<br/>segredos + URLs reais]
  E --> F[6. Build + push + release<br/>auth → registry → core → gateway → web]
  F --> G[7. Verificar logs e health]
  G --> H[8. Primeiro login rootuser<br/>trocar senha]
  H --> I[9. Domínio próprio + ACM<br/>opcional]
  I --> J[10. Módulos<br/>deploy-heroku-modules.md]
```

Nomes usados nos exemplos (troque `troque-olympus` pelo seu prefixo único; nomes de app são **globais** no Heroku):

| Serviço | App Heroku | Imagem |
| --- | --- | --- |
| auth-service | `troque-olympus-auth` | `docker/service.Dockerfile --build-arg SERVICE=auth-service` |
| registry-service | `troque-olympus-registry` | `... SERVICE=registry-service` |
| core-service | `troque-olympus-core` | `... SERVICE=core-service` |
| gateway | `troque-olympus-gateway` | `... SERVICE=gateway` |
| frontend | `troque-olympus-web` | `frontend/Dockerfile` |

> **URLs reais:** apps novos recebem um sufixo aleatório no domínio (ex.: `troque-olympus-auth-1a2b3c4d5e6f.herokuapp.com`).
> Nunca "adivinhe" a URL: copie em **Settings → Domains** de cada app ou rode
> `heroku apps:info -a troque-olympus-auth` (linha *Web URL*).

---

## 8. Passo a passo completo (Dashboard + CLI)

### 8.1 Conta, cartão e MFA

1. Acesse [signup.heroku.com](https://signup.heroku.com), preencha os dados e confirme o e-mail.
2. No primeiro login, configure a **autenticação multifator** (obrigatória no Heroku) com um app autenticador.
3. Clique no seu avatar (canto superior direito) → **Account settings** → aba **Billing** → **Add Credit Card**.
   Sem cartão não é possível criar dynos pagos nem add-ons.

### 8.2 Ferramentas na sua máquina

| Ferramenta | Como instalar (sem depender do Homebrew) | Verificar |
| --- | --- | --- |
| Heroku CLI | Instalador oficial para macOS (`.pkg`) em [devcenter.heroku.com/articles/heroku-cli](https://devcenter.heroku.com/articles/heroku-cli), **ou** `npm install -g heroku` (precisa de Node.js) | `heroku --version` |
| Docker Desktop | Já usado pelo projeto | `docker info` |
| openssl, curl | Já vêm no macOS | `openssl version` |

```bash
heroku login             # abre o navegador para autenticar (com MFA)
heroku container:login   # autentica o Docker no registry.heroku.com
```

> Mac com Apple Silicon (M1/M2/M3): o Heroku roda **linux/amd64**. Todo build abaixo usa `--platform linux/amd64`
> (mais lento, por emulação; o build Maven de cada serviço pode levar vários minutos).

### 8.3 (Opcional) Team e Pipeline

- **Team**: útil se mais pessoas vão administrar. Dashboard → menu de contas (canto superior esquerdo, onde aparece
  "Personal") → **Create a team** → nome → confirme o faturamento. Na CLI, acrescente `--team NOME` ao criar apps.
  Confira se há cobrança para o tipo de team escolhido.
- **Pipeline**: só organiza apps (ex.: staging/produção). Não é necessário para este deploy: app → aba **Deploy** →
  **Add this app to a pipeline**.

### 8.4 Criar os 5 apps

**Dashboard** (repita para cada app da tabela da seção 7):

1. [dashboard.heroku.com](https://dashboard.heroku.com) → botão **New** (canto superior direito) → **Create new app**.
2. **App name**: `troque-olympus-auth` (o Dashboard avisa se o nome já existe).
3. **Choose a region**: **United States** (mais perto do Brasil) ou **Europe**. Use a **mesma região** em todos os apps.
4. Se usar team, escolha-o em **App owner**. Clique **Create app**.
5. O Dashboard **não** oferece a opção de stack `container`: rode na CLI `heroku stack:set container -a <app>`.

**CLI** (equivalente, já com stack container):

```bash
for s in auth registry core gateway web; do
  heroku apps:create "troque-olympus-$s" --stack container --region us   # + --team NOME, se houver
done
```

### 8.5 Heroku Postgres (auth, registry e core)

**Dashboard** (para `-auth`, `-registry` e `-core`; **não** para `-gateway` nem `-web`):

1. Abra o app → aba **Resources** → campo **Add-ons** → digite `Heroku Postgres` → selecione.
2. Em **Plan name** escolha **Essential 0** (ou o plano decidido na seção 4.2) → **Submit Order Form**.
3. Aguarde o status ficar disponível. Em **Settings → Reveal Config Vars** aparecerá `DATABASE_URL` (não edite).

**CLI:**

```bash
for s in auth registry core; do
  heroku addons:create heroku-postgresql:essential-0 -a "troque-olympus-$s" --wait
done
heroku pg:info -a troque-olympus-auth     # plano, conexões, status
```

### 8.6 Config Vars por app

Primeiro gere os segredos **uma vez** (guarde num cofre; não salve em arquivo versionado):

```bash
openssl rand -hex 32                     # OLYMPUS_INTERNAL_KEY (mesmo valor em auth, registry, core e gateway)
openssl rand -base64 32                  # OLYMPUS_ENCRYPTION_KEY (só auth; sem ela as senhas SMTP por tenant se perdem)
echo "Oly-$(openssl rand -hex 10)"       # OLYMPUS_ROOT_PASSWORD (só auth; senha inicial do rootuser)
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private-key.pem   # OLYMPUS_JWT_PRIVATE_KEY (PKCS#8)
```

> O arquivo `*.pem` é ignorado pelo git (`.gitignore`), mas apague-o depois de configurar o app e guarde o conteúdo no
> cofre. `openssl genrsa` gera PKCS#1 e **não** funciona (veja [`environment-variables.md`](environment-variables.md)).

**Dashboard:** app → aba **Settings** → **Reveal Config Vars** → preencha **KEY** e **VALUE** → **Add**. Para o PEM,
cole o conteúdo inteiro do arquivo (várias linhas) no VALUE. Cada alteração reinicia o app.

Legenda: **Obr.** = obrigatória; **Seg.** = segredo. URLs abaixo são exemplos fictícios — use as reais (seção 7).
Modelo com todas as variáveis: [`deploy/heroku/config-vars.env.example`](../deploy/heroku/config-vars.env.example).
Catálogo completo de variáveis: [`environment-variables.md`](environment-variables.md).

**Comuns aos 4 apps Java** (auth, registry, core, gateway):

| Variável | Obr. | Seg. | Valor sugerido |
| --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | Sim | Não | `prod` |
| `OLYMPUS_ISSUER` | Sim | Não | `olympus` |
| `OLYMPUS_INTERNAL_KEY` | Sim | **Sim** | saída de `openssl rand -hex 32` (igual nos 4) |
| `JAVA_TOOL_OPTIONS` | Recomendada | Não | flags da [seção 6.1](#61-tamanho-dos-dynos-e-flags-da-jvm) conforme o dyno |

**`troque-olympus-auth`** (+ `DATABASE_URL` do add-on):

| Variável | Obr. | Seg. | Valor sugerido |
| --- | --- | --- | --- |
| `OLYMPUS_ROOT_PASSWORD` | Sim | **Sim** | `Oly-…` gerada acima (troque após o 1º login) |
| `OLYMPUS_ENCRYPTION_KEY` | Sim | **Sim** | `openssl rand -base64 32` |
| `OLYMPUS_JWT_PRIVATE_KEY` | Sim | **Sim** | conteúdo de `jwt-private-key.pem` |
| `OLYMPUS_PUBLIC_URL` | Sim | Não | `https://troque-olympus-web-xxxxxxxxxxxx.herokuapp.com` (ou seu domínio), sem barra final |
| `OLYMPUS_CORE_URL` | Sim | Não | `https://troque-olympus-core-xxxxxxxxxxxx.herokuapp.com` (auditoria) |
| `OLYMPUS_ROOT_EMAIL` | Não | Não | `admin@exemplo.com` |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | Recomendada | Não | `5` |
| `SERVER_TOMCAT_THREADS_MAX` | Recomendada | Não | `50` |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD` (seg.), `SMTP_FROM`, `SMTP_TLS` | Não | parcial | se quiser e-mail global (ou configure SMTP por tenant na UI) |

**`troque-olympus-registry`** (+ `DATABASE_URL`):

| Variável | Obr. | Seg. | Valor sugerido |
| --- | --- | --- | --- |
| `OLYMPUS_JWKS_URI` | Sim | Não | `https://troque-olympus-auth-xxxxxxxxxxxx.herokuapp.com/.well-known/jwks.json` |
| `OLYMPUS_CORE_URL` | Sim | Não | URL do core |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` / `SERVER_TOMCAT_THREADS_MAX` | Recomendada | Não | `5` / `50` |

**`troque-olympus-core`** (+ `DATABASE_URL`):

| Variável | Obr. | Seg. | Valor sugerido |
| --- | --- | --- | --- |
| `OLYMPUS_JWKS_URI` | Sim | Não | URL do auth + `/.well-known/jwks.json` |
| `OLYMPUS_AUTH_URL` | Sim | Não | URL do auth (backup) |
| `OLYMPUS_REGISTRY_URL` | Sim | Não | URL do registry (backup de módulos) |
| `OLYMPUS_GATEWAY_URL` | Sim | Não | URL do gateway (refresh de rotas após restore) |
| `OLYMPUS_FILES_DIR` | Sim | Não | `/tmp/olympus/files` |
| `OLYMPUS_BACKUPS_DIR` | Sim | Não | `/tmp/olympus/backups` |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` / `SERVER_TOMCAT_THREADS_MAX` | Recomendada | Não | `5` / `50` |

**`troque-olympus-gateway`** (sem banco):

| Variável | Obr. | Seg. | Valor sugerido |
| --- | --- | --- | --- |
| `OLYMPUS_AUTH_URL` / `OLYMPUS_REGISTRY_URL` / `OLYMPUS_CORE_URL` | Sim | Não | URLs reais dos 3 apps |
| `OLYMPUS_JWKS_URI` | Sim | Não | URL do auth + `/.well-known/jwks.json` |
| `OLYMPUS_CORS_ORIGINS` | Sim | Não | URL pública da UI (`https://troque-olympus-web-…herokuapp.com`; com domínio próprio, os dois separados por vírgula) |

**`troque-olympus-web`** (frontend, sem banco):

| Variável | Obr. | Seg. | Valor sugerido |
| --- | --- | --- | --- |
| `GATEWAY_URL` | Sim | Não | `https://troque-olympus-gateway-xxxxxxxxxxxx.herokuapp.com` (sem barra final) |
| `GATEWAY_HOST_HEADER` | Sim | Não | `troque-olympus-gateway-xxxxxxxxxxxx.herokuapp.com` (o host do gateway, sem `https://`) |

**CLI** (exemplo do auth; a saída do `config:set` mostra os valores, por isso é descartada):

```bash
heroku config:set -a troque-olympus-auth \
  SPRING_PROFILES_ACTIVE=prod OLYMPUS_ISSUER=olympus \
  OLYMPUS_INTERNAL_KEY="$INTERNAL_KEY" OLYMPUS_ROOT_PASSWORD="$ROOT_PASSWORD" \
  OLYMPUS_ENCRYPTION_KEY="$ENCRYPTION_KEY" OLYMPUS_JWT_PRIVATE_KEY="$(cat jwt-private-key.pem)" \
  OLYMPUS_PUBLIC_URL="https://troque-olympus-web-xxxxxxxxxxxx.herokuapp.com" \
  OLYMPUS_CORE_URL="https://troque-olympus-core-xxxxxxxxxxxx.herokuapp.com" \
  SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5 SERVER_TOMCAT_THREADS_MAX=50 \
  JAVA_TOOL_OPTIONS="-Xmx256m -Xss512k -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=64m -XX:MaxDirectMemorySize=64m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError" \
  >/dev/null
heroku config -a troque-olympus-auth --shell | cut -d= -f1    # confere só os NOMES
```

### 8.7 Construir e publicar as imagens

Não há botão no Dashboard para isso: é feito da sua máquina, na raiz do repositório.

```bash
APP=troque-olympus   # seu prefixo
heroku container:login

# Serviços Java (repita trocando o par serviço/app):
docker build --platform linux/amd64 --provenance=false -f docker/service.Dockerfile \
  --build-arg SERVICE=auth-service -t registry.heroku.com/$APP-auth/web .
docker push registry.heroku.com/$APP-auth/web
heroku container:release web -a $APP-auth
heroku ps:type web=standard-1x -a $APP-auth        # ou basic / standard-2x (core)

# Frontend:
docker build --platform linux/amd64 --provenance=false -t registry.heroku.com/$APP-web/web frontend
docker push registry.heroku.com/$APP-web/web
heroku container:release web -a $APP-web
```

O tipo de dyno também pode ser trocado no Dashboard: app → **Resources** → **Change Dyno Type** (ou o lápis ao lado do
processo `web`) → escolha → **Save**.

### 8.8 Ordem de subida e verificação

```mermaid
sequenceDiagram
  participant V as Você
  participant A as auth
  participant R as registry
  participant C as core
  participant G as gateway
  participant W as web
  V->>A: release (Flyway olympus_auth + rootuser)
  V->>R: release (JWKS do auth é lido sob demanda)
  V->>C: release
  V->>G: release (lê rotas do registry)
  V->>W: release (proxy /api → gateway)
  V->>W: abrir a URL e fazer login
```

Ordem: **bancos → auth → registry → core → gateway → web**. Depois de cada release:

```bash
heroku logs --tail -a troque-olympus-auth      # espere "Started ... in N seconds"
heroku ps -a troque-olympus-auth               # web.1: up
curl -fsS https://troque-olympus-auth-xxxxxxxxxxxx.herokuapp.com/actuator/health/readiness   # {"status":"UP"}
curl -fsS https://troque-olympus-web-xxxxxxxxxxxx.herokuapp.com/healthz                      # ok
```

No Dashboard: app → **More** (canto superior direito) → **View logs**; a aba **Resources** mostra o dyno ligado.

### 8.9 Primeiro acesso

1. Abra a URL do app **web** (botão **Open app** no Dashboard).
2. Entre com usuário `rootuser` e a senha de `OLYMPUS_ROOT_PASSWORD`.
3. Vá em **Meu perfil** e **troque a senha**. (A Config Var só é usada para criar o root no primeiro boot.)
4. Crie o tenant/branding e os usuários conforme [`tenants.md`](tenants.md) e [`branding.md`](branding.md).

### 8.10 Validação fim a fim

- [ ] `heroku ps` mostra `web.1: up` nos 5 apps; nenhum `crashed`.
- [ ] Login funciona e a tela inicial carrega (gateway, auth e JWKS OK).
- [ ] Administração → Usuários lista o `rootuser` (auth via gateway).
- [ ] Administração → Módulos abre (registry).
- [ ] Administração → Configurações → **Baixar backup** gera e baixa o arquivo (core → auth/registry por `/internal`).
- [ ] Chamar direto `https://<auth>/internal/backup/info` sem chave devolve **403** (proteção da chave interna).
- [ ] `heroku pg:info` mostra conexões bem abaixo do limite.

### 8.11 Domínio próprio + certificado (ACM)

Cadastre o domínio **só no app `web`** (os apps internos ficam com a URL herokuapp.com).

**Dashboard:** app `-web` → **Settings** → **Domains** → **Add domain** → digite `olympus.sua-empresa.com` → **Next** →
copie o **DNS Target** (algo como `xxxx.herokudns.com`). No seu provedor de DNS crie um **CNAME**
`olympus` → esse alvo. Depois, em **Settings → SSL Certificates** → **Configure SSL** → **Automatic Certificate
Management (ACM)** → **Continue** (exige dyno pago; o certificado sai em minutos após o DNS propagar).

**CLI:**

```bash
heroku domains:add olympus.sua-empresa.com -a troque-olympus-web
heroku certs:auto:enable -a troque-olympus-web
heroku certs:auto -a troque-olympus-web     # status do certificado
```

Depois atualize: `OLYMPUS_PUBLIC_URL` (auth) para `https://olympus.sua-empresa.com` e `OLYMPUS_CORS_ORIGINS`
(gateway) para `https://olympus.sua-empresa.com,https://troque-olympus-web-xxxxxxxxxxxx.herokuapp.com`.

---

## 9. Automação opcional: `scripts/heroku/olympus-heroku.sh`

Faz as seções 8.4 a 8.7 de forma idempotente (pode rodar de novo sem duplicar nada):

```bash
cp deploy/heroku/heroku.env.example deploy/heroku/heroku.env   # gitignored: APP_PREFIX, região, planos, team
scripts/heroku/olympus-heroku.sh create    # apps (stack container) + Heroku Postgres
scripts/heroku/olympus-heroku.sh config    # Config Vars com as URLs reais lidas do Heroku
scripts/heroku/olympus-heroku.sh deploy    # build amd64 + push + release, na ordem auth→registry→core→gateway→web
scripts/heroku/olympus-heroku.sh status    # dynos + health de cada app
# só um serviço: scripts/heroku/olympus-heroku.sh deploy gateway
```

| Comportamento | Detalhe |
| --- | --- |
| Segredos | Usa `deploy/heroku/secrets.local.env` (gitignored, permissão 0600) se existir; senão reaproveita os valores já configurados no Heroku; só gera novos (com `openssl`) se não houver nenhum. **Nunca imprime** segredos (a saída do `heroku config:set` é descartada) |
| Chave de criptografia | Nunca é trocada se já existir (trocar quebraria as senhas SMTP salvas) |
| Senha inicial do root | Fica em `ROOT_PASSWORD` no arquivo de segredos local |
| Limitação | Segredos passam como argumento do `heroku config:set` e ficam visíveis em `ps` por instantes na sua máquina |

O script nunca foi executado contra um Heroku real neste repositório (só validado com `bash -n`, ShellCheck e uma CLI
simulada); rode primeiro `create` e confira no Dashboard.

---

## 10. Operação: atualizar, rollback, escalar, logs, remover

| Tarefa | Dashboard | CLI |
| --- | --- | --- |
| Atualizar um serviço | — | `scripts/heroku/olympus-heroku.sh deploy core` (ou seção 8.7) |
| Rollback | app → **Activity** → release anterior → **Roll back to here** | `heroku releases -a APP` e `heroku releases:rollback v12 -a APP` |
| Reiniciar | **More** → **Restart all dynos** | `heroku ps:restart -a APP` |
| Trocar tamanho | **Resources** → **Change Dyno Type** | `heroku ps:type web=standard-2x -a APP` |
| Escalar (Standard+) | **Resources** → lápis do `web` → quantidade | `heroku ps:scale web=2 -a APP` |
| Logs | **More** → **View logs** | `heroku logs --tail -a APP` |
| Banco | **Resources** → Heroku Postgres → **Datastores** | `heroku pg:info`, `heroku pg:psql -a APP` |
| Remover tudo | cada app → **Settings** → **Delete app** (apaga também o Postgres) | `heroku apps:destroy -a APP --confirm APP` |

Escala: auth, registry e gateway aceitam mais de 1 dyno (chave JWT fixa via `OLYMPUS_JWT_PRIVATE_KEY`); o limite de
login fica por dyno (memória). O **core deve ficar com 1 dyno** (seção 5). Rollback reverte imagem e Config Vars, mas
**não** desfaz migrations Flyway já aplicadas — faça backup pela UI antes de atualizar.

Antes de remover: baixe um backup pela UI e, se quiser uma cópia bruta, `heroku pg:backups:capture` +
`heroku pg:backups:download` em cada app com banco.

---

## 11. Troubleshooting

| Sintoma / código | Causa provável | Como resolver |
| --- | --- | --- |
| **R10 Boot timeout** | Spring + Flyway passaram de 60 s, ou o processo não abriu `$PORT` | Flags da seção 6.1, dyno maior, pedir boot timeout maior (seção 6.2). Confirme nos logs `Tomcat started on port <PORT>` (o número deve ser o `$PORT`, não 8081) |
| **H10 App crashed** | Processo saiu: segredo recusado pelo perfil `prod`, banco inacessível, OOM | `heroku logs -a APP`; procure `Refusing to start with insecure production configuration` ou `DATABASE_URL ...` |
| **H12 Request timeout** (30 s) | Chamada síncrona longa (ex.: upload grande de backup atravessando 3 roteadores) | Prefira backups menores; o roteador exige o 1º byte da resposta em 30 s e depois ≤ 55 s entre bytes. Para restaurar arquivos muito grandes, use um ambiente Docker |
| **H14 No web processes running** | Release sem dyno ligado | `heroku ps:scale web=1 -a APP` |
| **R14 Memory quota exceeded / R15** | JVM maior que o dyno (`JAVA_TOOL_OPTIONS` ausente) | Configure as flags da seção 6.1 ou suba para Standard-2X |
| `container:release` falha / manifesto não suportado | Imagem multi-arquitetura ou com *attestations* do buildx | Use `--platform linux/amd64 --provenance=false`; se o seu Docker não aceitar `--provenance`, remova a flag ou exporte `BUILDX_NO_DEFAULT_ATTESTATIONS=1`. Não existe "ImagePullBackOff" no Heroku: erros de imagem aparecem no `release` ou no boot |
| `FATAL: too many connections` | Pool maior que o limite do plano | `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5`; `heroku pg:killall -a APP` em emergência |
| `no pg_hba.conf entry ... SSL off` / erro de SSL | Conexão sem SSL | Não defina `DB_URL` manualmente sem `?sslmode=require`; deixe a conversão automática |
| `DATABASE_URL must ...` no log | `DATABASE_URL` não é `postgres://usuario:senha@host/banco` | Confira o add-on em **Resources**; não edite `DATABASE_URL` à mão |
| UI carrega mas `/api` dá 404 "no such app" ou volta a página da UI | `GATEWAY_HOST_HEADER` ausente/errado: o roteador recebeu o Host do app web | Defina `GATEWAY_HOST_HEADER` = host do gateway (sem `https://`) |
| `/api` dá 502 no web; log do nginx com `upstream SSL certificate verify error` | `GATEWAY_URL` com host errado, ou alvo sem certificado válido | Confira `GATEWAY_URL` e `GATEWAY_HOST_HEADER` (mesmo host) |
| 502 esporádicos no web depois de muitas horas | O nginx resolve o DNS do gateway só no boot e o IP do roteador mudou | `heroku ps:restart -a troque-olympus-web` (o reinício diário costuma evitar) |
| Frontend não sobe; log `... is not writable` ou sem `listen` | Templates do nginx não renderizados (uid diferente de 101 ou entrypoint ignorado) | Confira os logs `20-envsubst-on-templates.sh`; reporte — o wrapper `olympus-entrypoint.sh` trata o caso `/bin/sh -c` |
| CORS 403 nas chamadas da UI | `OLYMPUS_CORS_ORIGINS` sem a URL pública | Inclua `https://<web>` e o domínio próprio, separados por vírgula |
| 401 em tudo depois do login | `OLYMPUS_JWKS_URI` errado em registry/core/gateway, ou `OLYMPUS_ISSUER` diferente | Use a URL real do auth + `/.well-known/jwks.json`; `OLYMPUS_ISSUER=olympus` em todos |
| 403 "Invalid internal key" nos logs (backup, rotas) | `OLYMPUS_INTERNAL_KEY` diferente entre os apps | Mesmo valor nos 4 apps Java |
| Backup: "Backup e restauração desativados" (`STORAGE_UNAVAILABLE`) | Diretório sem escrita | `OLYMPUS_BACKUPS_DIR=/tmp/olympus/backups` e `OLYMPUS_FILES_DIR=/tmp/olympus/files` |
| Arquivos enviados sumiram | Disco efêmero (restart diário/deploy) | Esperado no Heroku (seção 5) |
| Gateway sem rotas de módulos | Registry fora do ar / chave interna errada / `OLYMPUS_REGISTRY_URL` errado | `heroku logs -a ...-gateway`: `Could not load module routes from registry` |
| Porta errada | `SERVER_PORT` definido como Config Var | Remova `SERVER_PORT`: ele tem precedência sobre `PORT` |

---

## 12. O que não foi verificado e referências

Validado neste repositório: testes Maven (`verify` com cobertura) de `olympus-common` e dos 4 serviços, Hadolint dos
Dockerfiles, ShellCheck/`bash -n` dos scripts, renderização simulada do template nginx e ensaio do script com uma CLI
`heroku` falsa.

**Não verificado** (sem conta Heroku e sem Docker no ambiente onde este guia foi escrito):

| Item | Como validar |
| --- | --- |
| Deploy real nos dynos (boot, memória, tempos) | Seguir a seção 8 e observar `heroku logs` |
| Build/execução das imagens alteradas (frontend) | `docker compose up -d --build` local e abrir `http://localhost:3000` |
| Sintaxe/flags atuais da CLI (`container:release`, `addons:create --wait`, `ps:type`, `apps:info --shell`) | `heroku container --help`, `heroku addons:create --help`, `heroku ps:type --help`, `heroku apps:info --help` |
| Como o runtime executa `ENTRYPOINT`/`CMD` e com qual uid | Logs do primeiro release do app web |
| Preços e limites (dynos, Postgres, boot timeout) | Páginas oficiais abaixo |
| Suporte a Container Registry na geração "Fir" | Documentação do Heroku |

Documentação oficial: [Container Registry & Runtime](https://devcenter.heroku.com/articles/container-registry-and-runtime) ·
[Dynos e reinício diário](https://devcenter.heroku.com/articles/dynos) ·
[Erros H/R](https://devcenter.heroku.com/articles/error-codes) ·
[Request timeout](https://devcenter.heroku.com/articles/request-timeout) ·
[Heroku Postgres](https://devcenter.heroku.com/articles/heroku-postgresql) ·
[Conectar em Java](https://devcenter.heroku.com/articles/connecting-heroku-postgres#connecting-in-java) ·
[ACM](https://devcenter.heroku.com/articles/automated-certificate-management) ·
[Private Spaces](https://devcenter.heroku.com/articles/private-spaces) ·
[Preços](https://www.heroku.com/pricing).
