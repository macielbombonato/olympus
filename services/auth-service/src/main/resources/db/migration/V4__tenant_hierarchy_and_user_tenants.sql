-- Tenant hierarchy: an optional master tenant. Locking a master blocks its descendants, but that effective status is
-- computed at runtime and never written to the children (unlocking the master restores their own status).
-- The foreign key is deferred so a backup restore can insert children before their master; the backup engine runs
-- SET CONSTRAINTS ALL IMMEDIATE before finishing, so a dangling master still fails the restore (and its dry run).
alter table tenant add column parent_tenant_id uuid;
alter table tenant add constraint tenant_parent_fk foreign key (parent_tenant_id) references tenant (id)
    deferrable initially deferred;
alter table tenant add constraint tenant_parent_not_self_ck check (parent_tenant_id is null or parent_tenant_id <> id);
create index ix_tenant_parent on tenant (parent_tenant_id);

-- Tenants a user is authorized to enter (besides the descendants of each one). The home tenant
-- (app_user.tenant_id) is always one of them.
create table user_tenant (
    user_id uuid not null references app_user (id) on delete cascade,
    tenant_id uuid not null references tenant (id) on delete cascade,
    primary key (user_id, tenant_id)
);

create index ix_user_tenant_tenant on user_tenant (tenant_id);

insert into user_tenant (user_id, tenant_id) select id, tenant_id from app_user;
