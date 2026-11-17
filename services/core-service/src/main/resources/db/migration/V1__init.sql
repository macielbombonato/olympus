CREATE TABLE audit_event (
    id bigserial PRIMARY KEY,
    service varchar(100) NOT NULL,
    entity varchar(100) NOT NULL,
    entity_id varchar(128),
    action varchar(50) NOT NULL,
    tenant_key varchar(64),
    actor_id varchar(64),
    actor_username varchar(255),
    details text,
    occurred_at timestamptz NOT NULL
);

CREATE INDEX idx_audit_event_occurred_at ON audit_event (occurred_at DESC);
CREATE INDEX idx_audit_event_entity ON audit_event (entity);
CREATE INDEX idx_audit_event_tenant_key ON audit_event (tenant_key);

CREATE TABLE stored_file (
    id uuid PRIMARY KEY,
    tenant_key varchar(64) NOT NULL,
    entity varchar(64) NOT NULL,
    entity_id varchar(64) NOT NULL,
    original_name varchar(255) NOT NULL,
    stored_path varchar(1024) NOT NULL,
    content_type varchar(127) NOT NULL,
    size bigint NOT NULL,
    public_read boolean NOT NULL,
    uploaded_by uuid,
    created_at timestamptz NOT NULL
);

CREATE INDEX idx_stored_file_lookup ON stored_file (tenant_key, entity, entity_id);

CREATE TABLE custom_field (
    id uuid PRIMARY KEY,
    tenant_key varchar(64) NOT NULL,
    name varchar(64) NOT NULL,
    label varchar(255) NOT NULL,
    type varchar(32) NOT NULL,
    default_value text,
    required boolean NOT NULL,
    sort_order integer NOT NULL,
    options jsonb,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT uq_custom_field_tenant_name UNIQUE (tenant_key, name)
);

CREATE TABLE custom_field_value (
    id uuid PRIMARY KEY,
    field_id uuid NOT NULL REFERENCES custom_field (id) ON DELETE CASCADE,
    user_id uuid NOT NULL,
    value text,
    CONSTRAINT uq_custom_field_value_field_user UNIQUE (field_id, user_id)
);

CREATE INDEX idx_custom_field_value_user ON custom_field_value (user_id);
