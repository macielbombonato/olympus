# ADR 0006 — PostgreSQL, one database per service, Flyway migrations

- Status: accepted

## Decision

- **Databases:** each service owns its own database:
  - `olympus_auth` for `auth-service`.
  - `olympus_registry` for `registry-service`.
  - `olympus_core` for `core-service`.
  - The gateway is stateless.
  - Modules own their databases too, in their own compose, never inside this Postgres ([ADR 0009](0009-module-sdk-db-per-module-tenant-isolation.md)).
- **Cross-service references** are plain ids (e.g. `custom_field_value.user_id`, `file.entity_id`), with no foreign keys across services.
- **Migrations:** Flyway runs each service's migrations (`src/main/resources/db/migration`) at startup. Hibernate is set to `ddl-auto=validate`, so the schema is never generated.
- **Local and Compose:**
  - A single `postgres:17-alpine` container hosts the three databases.
  - `docker/postgres/init-databases.sh` creates them on first start.
  - Each service connects with its own `DB_URL`.
- **Kubernetes:** the dev overlay includes a single in-cluster Postgres (`k8s/components/postgres`). For production, point each service's `DB_URL` at a managed instance, or at separate instances for stronger isolation.

## Consequences

- Services can migrate independently, and a schema change in one cannot break another.
- There are no cross-service joins: the UI composes data through APIs (e.g. user + custom-field values).
- Consistency across services is eventual. Audit events are published asynchronously, and losing one is logged, not fatal.
- Two schema pitfalls were caught by the end-to-end smoke test and are now avoided:
  - Reserved SQL words such as `system_user` must not be used as column names.
  - Long text columns are mapped as `text`, not `LONG32VARCHAR`.
