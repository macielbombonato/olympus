# ADR 0008 — Módulos em repositórios e projetos Compose independentes

- **Status:** aceita (complementada por [ADR 0009](0009-module-sdk-db-per-module-tenant-isolation.md) e [ADR 0011](0011-sdk-github-distribution-latest-and-semver.md))

## Contexto

Módulos são serviços HTTP descobertos em runtime pelo `registry-service`. Equipes precisam desenvolver, versionar, reiniciar e publicar módulos em repositórios independentes sem afetar o núcleo nem os demais módulos.

## Decisão

- **Um repositório Git por módulo:** módulos vivem fora da árvore do `olympus`, herdam `spring-boot-starter-parent` e consomem apenas `net.bombonato.olympus:olympus-module-sdk` via GitHub Packages. O template reside em `templates/module` e é copiado/parametrizado por `./scripts/new-module.sh <dest> <key> [porta] [route-prefix]`.
- **Um projeto Compose por módulo:** o `docker-compose.yml` da raiz cria a rede nomeada **`olympus-net`**. Cada módulo declara `name: olympus-<key>-module`, sobe sua própria aplicação + banco privado `<key>-db` e apenas a aplicação entra em `olympus-net` (como rede externa).
- **Acessível somente via Olympus:** o compose do módulo **não publica portas no host** (`expose` apenas). Usuário/gateway alcançam o módulo por `http://<key>-module:<porta>` na rede `olympus-net`. `docker-compose.debug.yml` fica restrito a depuração opt-in em `127.0.0.1:<porta>`.
- **Ordem de subida:** plataforma primeiro (`docker compose up -d --build` na raiz, criando `olympus-net`), depois cada módulo em qualquer ordem.
- **Cadastro explícito:** o administrador cadastra `http://<key>-module:<porta>` em **Módulos → Registrar módulo**.
- **Kubernetes:** cada módulo traz sua própria pasta `k8s/` com Deployment, Service, StatefulSet PostgreSQL e NetworkPolicy.

## Comportamento quando um módulo cai

- **Restante da plataforma continua operando:** apenas `/api/modules/<prefix>/**` falha.
- **Gateway:** `ModuleUnavailableFilter` converte conexão recusada/host desconhecido em `503` `problem+json` (`Retry-After: 10`) e timeout em `504`.
- **Registry:** marca `healthStatus = DOWN` na próxima sondagem (`OLYMPUS_HEALTH_INTERVAL`, padrão 30s) mantendo a rota; quando o container volta, recupera sozinho sem novo cadastro.
- **Frontend:** exibe estado amigável "Módulo offline" com botão de recarregar, preservando demais menus.
