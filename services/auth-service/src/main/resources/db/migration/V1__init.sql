create table tenant (
    id uuid primary key default gen_random_uuid(),
    key varchar(64) not null unique,
    name varchar(200) not null,
    theme varchar(32) not null default 'blue',
    status varchar(16) not null default 'ACTIVE',
    show_ads boolean not null default false,
    ad_client varchar(200),
    ad_slot varchar(200),
    analytics_id varchar(200),
    send_auth_email boolean not null default false,
    email_use_tenant_config boolean not null default false,
    email_from varchar(320),
    smtp_host varchar(255),
    smtp_port integer,
    smtp_username varchar(255),
    smtp_password_enc text,
    smtp_tls boolean not null default true,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    created_by varchar(255),
    updated_by varchar(255),
    constraint tenant_status_ck check (status in ('ACTIVE', 'LOCKED'))
);

create table permission_group (
    id uuid primary key default gen_random_uuid(),
    name varchar(200) not null unique,
    description varchar(500),
    status varchar(16) not null default 'ACTIVE',
    root boolean not null default false,
    system_group boolean not null default false,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    created_by varchar(255),
    updated_by varchar(255),
    constraint permission_group_status_ck check (status in ('ACTIVE', 'LOCKED'))
);

create table app_user (
    id uuid primary key default gen_random_uuid(),
    tenant_id uuid not null references tenant (id),
    username varchar(100) not null unique,
    email varchar(320) not null unique,
    name varchar(200) not null,
    mobile varchar(40),
    password_hash varchar(100) not null,
    status varchar(16) not null default 'ACTIVE',
    system_account boolean not null default false,
    locale varchar(16) not null default 'en',
    avatar_file_id uuid,
    sign_in_count bigint not null default 0,
    current_sign_in_at timestamptz,
    current_sign_in_ip varchar(64),
    last_sign_in_at timestamptz,
    last_sign_in_ip varchar(64),
    created_at timestamptz not null,
    updated_at timestamptz not null,
    created_by varchar(255),
    updated_by varchar(255),
    constraint app_user_status_ck check (status in ('ACTIVE', 'LOCKED'))
);

create index ix_app_user_tenant on app_user (tenant_id);

create table user_group (
    user_id uuid not null references app_user (id) on delete cascade,
    group_id uuid not null references permission_group (id) on delete cascade,
    primary key (user_id, group_id)
);

create table group_permission (
    group_id uuid not null references permission_group (id) on delete cascade,
    permission varchar(128) not null,
    primary key (group_id, permission)
);

create table user_permission (
    user_id uuid not null references app_user (id) on delete cascade,
    permission varchar(128) not null,
    primary key (user_id, permission)
);

create table refresh_token (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references app_user (id) on delete cascade,
    tenant_id uuid not null references tenant (id) on delete cascade,
    token_hash varchar(64) not null unique,
    family_id uuid not null,
    expires_at timestamptz not null,
    created_at timestamptz not null,
    used_at timestamptz,
    revoked_at timestamptz,
    replaced_by_id uuid,
    user_agent varchar(512),
    ip varchar(64)
);

create index ix_refresh_token_family on refresh_token (family_id);
create index ix_refresh_token_user on refresh_token (user_id);
create index ix_refresh_token_tenant on refresh_token (tenant_id);

create table password_reset_token (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references app_user (id) on delete cascade,
    token_hash varchar(64) not null unique,
    expires_at timestamptz not null,
    used_at timestamptz,
    created_at timestamptz not null
);

create index ix_password_reset_user on password_reset_token (user_id);

-- private_pem is a development convenience. Production injects OLYMPUS_JWT_PRIVATE_KEY and does not need this row.
create table signing_key (
    kid varchar(64) primary key,
    public_pem text not null,
    private_pem text not null,
    created_at timestamptz not null,
    active boolean not null default true
);
