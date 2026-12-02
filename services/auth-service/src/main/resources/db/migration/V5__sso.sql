-- SSO identity providers (OIDC). A global provider (tenant_id null) is offered to every tenant; a tenant provider only
-- accepts users that may enter its tenant and issues the session in that tenant. client_secret_enc is AES-256-GCM
-- with OLYMPUS_ENCRYPTION_KEY (same scheme as tenant.smtp_password_enc).
create table sso_provider (
    id uuid primary key default gen_random_uuid(),
    key varchar(64) not null unique,
    type varchar(16) not null default 'OIDC',
    display_name varchar(100) not null,
    issuer_uri varchar(500) not null,
    client_id varchar(255) not null,
    client_secret_enc text,
    scopes varchar(500) not null default 'openid email profile',
    enabled boolean not null default false,
    global boolean not null default false,
    tenant_id uuid references tenant (id) on delete cascade,
    allowed_hosted_domain varchar(255),
    created_at timestamptz not null,
    updated_at timestamptz not null,
    created_by varchar(255),
    updated_by varchar(255),
    constraint sso_provider_type_ck check (type in ('OIDC')),
    constraint sso_provider_scope_ck check ((global and tenant_id is null) or (not global and tenant_id is not null))
);

create index ix_sso_provider_tenant on sso_provider (tenant_id);

-- Link between an IdP account (claim "sub" of a provider) and an Olympus user. Created on the first SSO login, which
-- matched the user by verified e-mail; later logins match by subject only.
create table sso_identity (
    id uuid primary key default gen_random_uuid(),
    provider_id uuid not null references sso_provider (id) on delete cascade,
    external_subject varchar(255) not null,
    user_id uuid not null references app_user (id) on delete cascade,
    created_at timestamptz not null,
    constraint sso_identity_subject_uk unique (provider_id, external_subject)
);

create index ix_sso_identity_user on sso_identity (user_id);
