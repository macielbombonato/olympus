# ADR 0006 — PostgreSQL, um banco por serviço e migrations Flyway

- **Status:** aceita

## Decisão

- **Isolamento de bancos:** cada serviço possui seu próprio banco PostgreSQL:
  - `olympus_auth` (`auth-service`)
  - `olympus_registry` (`registry-service`)
  - `olympus_core` (`core-service`)
  - O `gateway` é stateless.
  - Todo módulo também possui seu próprio PostgreSQL em seu próprio `docker-compose.yml` ([ADR 0009](0009-module-sdk-db-per-module-tenant-isolation.md)).
- **Referências entre serviços:** apenas UUIDs simples (sem chaves estrangeiras entre bancos).
- **Migrations:** Flyway executa os scripts em `src/main/resources/db/migration` na subida, com `spring.jpa.hibernate.ddl-auto=validate`.
- **Docker Compose local:** um container `postgres:17-alpine` hospeda os três bancos da plataforma criados por `docker/postgres/init-databases.sh` e publicados no host apenas na porta `5434`.
- **Kubernetes:** overlay `dev` inclui Postgres em cluster (`k8s/components/postgres`); `prod` aponta cada serviço para sua instância gerenciada via `DB_URL`.

## Consequências

- Evolução independente de schemas sem acoplamento entre serviços.
- Não há `JOIN` entre bancos (o frontend compõe visões via APIs).
- Consistência de auditoria é eventual (publicação assíncrona no `core-service`).
