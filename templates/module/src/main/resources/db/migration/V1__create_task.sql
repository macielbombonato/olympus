-- Module-owned schema (this module's own PostgreSQL database, never olympus_*).
-- Every business table carries tenant_id (filled and enforced by olympus-module-sdk) and the SDK audit columns.
create table task (
    id              uuid                     primary key,
    tenant_id       uuid                     not null,
    title           varchar(200)             not null,
    done            boolean                  not null default false,
    created_at      timestamp with time zone not null,
    created_by      uuid,
    created_by_name varchar(200),
    updated_at      timestamp with time zone not null,
    updated_by      uuid
);

create index ix_task_tenant_created on task (tenant_id, created_at, id);
create index ix_task_tenant_owner on task (tenant_id, created_by);
