-- Platform-wide branding (one row): the application name shown in the header / browser tab and the
-- selected colour palette. A single row (id = 1) keeps this the smallest possible settings store.
CREATE TABLE branding (
    id smallint PRIMARY KEY,
    app_name varchar(40) NOT NULL,
    palette_id varchar(32) NOT NULL,
    updated_at timestamptz NOT NULL,
    updated_by varchar(255),
    CONSTRAINT ck_branding_single_row CHECK (id = 1)
);

INSERT INTO branding (id, app_name, palette_id, updated_at, updated_by)
VALUES (1, 'Olympus', 'olympus', now(), 'system');
