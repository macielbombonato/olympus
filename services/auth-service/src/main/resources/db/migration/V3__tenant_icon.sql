-- Header / favicon mark. Existing tenants keep the Olympus temple (the previous logo).
alter table tenant add column icon_id varchar(32) not null default 'olympus';

alter table tenant drop constraint tenant_palette_ck;
alter table tenant add constraint tenant_palette_ck check (
    palette_id in ('olympus', 'forest', 'sunset', 'slate', 'ocean', 'amber', 'violet', 'crimson')
);

alter table tenant add constraint tenant_icon_ck check (
    icon_id in (
        'olympus', 'building', 'bolt', 'leaf', 'sun', 'moon', 'shield', 'compass',
        'rocket', 'hexagon', 'waves', 'mountain', 'star', 'flame', 'crown', 'globe',
        'anchor', 'diamond', 'atom', 'droplet', 'feather', 'spark', 'key', 'paw'
    )
);
