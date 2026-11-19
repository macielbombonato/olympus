-- Branding belongs to the tenant: application name + colour palette id (colours themselves live in the frontend).
-- The old free-form Mantine `theme` colour is replaced by the palette; its closest palette is kept.
alter table tenant add column app_name varchar(40);
alter table tenant add column palette_id varchar(32) not null default 'olympus';

update tenant set
    app_name = 'Olympus',
    palette_id = case theme
        when 'green' then 'forest'
        when 'teal' then 'forest'
        when 'orange' then 'sunset'
        when 'red' then 'sunset'
        when 'pink' then 'sunset'
        when 'cyan' then 'slate'
        else 'olympus'
    end;

alter table tenant alter column app_name set not null;
alter table tenant alter column app_name set default 'Olympus';
alter table tenant add constraint tenant_palette_ck check (palette_id in ('olympus', 'forest', 'sunset', 'slate'));
alter table tenant drop column theme;

-- The platform-wide branding setting (and its permission) is gone; tenant branding uses TENANT_CREATE / TENANT_EDIT.
delete from group_permission where permission = 'BRANDING_MANAGE';
delete from user_permission where permission = 'BRANDING_MANAGE';
