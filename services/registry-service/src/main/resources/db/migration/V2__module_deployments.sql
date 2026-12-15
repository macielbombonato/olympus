CREATE TABLE module_deployment (
    id            UUID PRIMARY KEY,
    slug          VARCHAR(40)   NOT NULL,
    source_type   VARCHAR(20)   NOT NULL,
    git_url       VARCHAR(1000),
    git_ref       VARCHAR(120),
    archive_name  VARCHAR(255),
    base_url      VARCHAR(500),
    module_id     UUID,
    status        VARCHAR(30)   NOT NULL DEFAULT 'INSTALLING',
    last_job_id   VARCHAR(64),
    last_error    VARCHAR(2000),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by    VARCHAR(100),
    updated_by    VARCHAR(100),
    CONSTRAINT uk_module_deployment_slug UNIQUE (slug)
);
