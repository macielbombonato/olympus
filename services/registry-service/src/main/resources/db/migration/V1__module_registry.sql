CREATE TABLE module (
    id                   UUID PRIMARY KEY,
    key                  VARCHAR(40)   NOT NULL,
    name                 VARCHAR(200)  NOT NULL,
    description          VARCHAR(2000),
    version              VARCHAR(50),
    base_url             VARCHAR(500)  NOT NULL,
    route_prefix         VARCHAR(40)   NOT NULL,
    health_path          VARCHAR(500)  NOT NULL DEFAULT '/actuator/health',
    ui_url               VARCHAR(1000),
    icon                 VARCHAR(100),
    enabled              BOOLEAN       NOT NULL DEFAULT FALSE,
    health_status        VARCHAR(20)   NOT NULL DEFAULT 'UNKNOWN',
    last_health_check_at TIMESTAMP WITH TIME ZONE,
    last_health_error    VARCHAR(2000),
    menu_items           JSONB         NOT NULL DEFAULT '[]'::jsonb,
    public_paths         JSONB         NOT NULL DEFAULT '[]'::jsonb,
    i18n                 JSONB         NOT NULL DEFAULT '{}'::jsonb,
    created_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by           VARCHAR(100),
    updated_by           VARCHAR(100),
    CONSTRAINT uk_module_key UNIQUE (key),
    CONSTRAINT uk_module_route_prefix UNIQUE (route_prefix)
);

CREATE TABLE module_permission (
    id          UUID PRIMARY KEY,
    module_id   UUID          NOT NULL REFERENCES module (id) ON DELETE CASCADE,
    key         VARCHAR(100)  NOT NULL,
    description VARCHAR(500),
    CONSTRAINT uk_module_permission_key UNIQUE (key)
);

CREATE INDEX ix_module_permission_module ON module_permission (module_id);
