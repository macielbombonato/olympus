# Branding

Branding of the Olympus shell (not the plugin modules) belongs to the **tenant**. Each tenant has its own application
name, icon and color palette; there is no platform-wide branding setting.

## What is configurable (per tenant)

| Setting | Where it shows | Limits |
|---|---|---|
| Application name (`appName`) | Header logo, sign-in page, `document.title` (`{Page} · {Name}` on inner pages, `{Name}` alone otherwise) | 1–40 characters, trimmed, no control characters. Default `Olympus` |
| Icon (`iconId`) | Header mark (next to the name), sign-in page, browser tab favicon | One of the catalog ids below. Default `olympus` (the temple mark the shell used before icons were configurable) |
| Color palette (`paletteId`) | Primary / accent colors, header and side-navigation tint, in **both** light and dark schemes. Also tints the favicon | One of `olympus`, `forest`, `sunset`, `slate`, `ocean`, `amber`, `violet`, `crimson`. Default `olympus` |

The palette is the only color source of the shell (there is no separate tenant theme color). The light/dark toggle in
the header is a personal preference of each user and does not depend on the tenant.

The favicon is generated in the browser from the same glyph as the header, drawn in white on a rounded square filled
with the palette primary of the **current** color scheme. It updates when the tenant, the palette or the color scheme
changes, including on the sign-in page (from the public branding payload). No full reload is required.

## Where to change it

**Administration → Tenants** (`/tenants`):

- **New tenant** → tab **Branding** → type the application name, click an icon in the grid, click a palette card → **Save** (`TENANT_CREATE`).
- Row menu **Edit** → tab **Branding** → change name / icon / palette → **Save** (`TENANT_EDIT`).

The icon grid shows each glyph with a short label. The stored value is a stable id (`bolt`, `leaf`, …), not a Tabler
export name, and there is no free-text icon field. `rootuser` and members of a Root group always have these
permissions. Saving the tenant you are signed into re-brands your shell at once (name, colors, header mark and tab
icon); other users of that tenant see it on their next `me` refresh / page load. The old `/branding` route redirects
to `/tenants`.

## Which branding is shown

| Situation | Branding |
|---|---|
| Signed in | The session tenant (`Me.tenant.appName` / `paletteId` / `iconId`) |
| Tenant switch (header tenant menu or Tenants page) | The new tenant, immediately (the new `TokenResponse.user` carries it); nothing of the previous tenant is kept |
| Reloading a signed-in tab | The last session tenant's branding (local cache) until the session resumes, then `me` |
| Sign-in page with a tenant key typed (Advanced) | That tenant; unknown or locked key → default tenant (and "tenant not found") |
| Sign-in page without a key / after logout | The default tenant (`OLYMPUS_DEFAULT_TENANT`, `default`) |

An `iconId` that is missing or no longer in the catalog is read back as `olympus`. Writing an unknown id returns `400`.

## API (auth-service, via the gateway at `/api/auth`)

| Method | Path | Access |
|---|---|---|
| `GET` | `/api/auth/tenants/public/branding[?tenant={key}]` | **Public** (no token): `{ "appName", "paletteId", "iconId" }` of the tenant `key`, or of the default tenant without `tenant`; `404` for an unknown or locked tenant |
| `POST` | `/api/auth/tenants` | `TENANT_CREATE`; body includes optional `appName`, `paletteId`, `iconId` (defaults `Olympus` / `olympus` / `olympus`) |
| `PUT` | `/api/auth/tenants/{id}` | `TENANT_EDIT`; blank / omitted `appName`, `paletteId` or `iconId` keep the current value; `400` for an invalid name, unknown palette or unknown icon; audited with the branding values |

`Tenant` and `Me.tenant` responses carry `appName`, `paletteId` and `iconId`. The public read is under auth-service's
existing `/tenants/public/**` public path and exposes nothing else; the gateway does not authenticate platform routes,
so no gateway change is needed. Columns `tenant.app_name` / `tenant.palette_id` come from migration
`V2__tenant_branding.sql`. Column `tenant.icon_id` (default `olympus` for existing rows) and the widened palette check
come from `V3__tenant_icon.sql`.

The former platform-wide setting is gone: core-service `GET/PUT /api/core/branding` and table `branding` were removed
(`V3__drop_branding.sql` on core-service), as was the `BRANDING_MANAGE` permission (stale grants deleted by the auth
migration `V2__tenant_branding.sql`).

Adding a palette: add its id to `TenantBranding.PALETTE_IDS` and to the `tenant_palette_ck` check (new auth-service
migration), to `PALETTES` / `PALETTE_IDS` (`frontend/src/branding/palettes.ts`) plus its labels in
`i18n/locales/*/branding.json`. `palettes.test.ts` enforces contrast for every palette.

Adding an icon: add a stable id (not the Tabler export name) to `TenantBranding.ICON_IDS`, to the `tenant_icon_ck`
check, to `APP_ICON_IDS` and the component map in `frontend/src/branding/icons.ts`, and a short label in
`i18n/locales/*/branding.json`. The picker and the favicon both use that map.

## Icons

| Id | English | pt-BR | Glyph |
|---|---|---|---|
| `olympus` | Temple | Templo | bank / temple (previous logo; the default) |
| `building` | Building | Prédio | building |
| `bolt` | Bolt | Raio | lightning bolt |
| `leaf` | Leaf | Folha | leaf |
| `sun` | Sun | Sol | sun |
| `moon` | Moon | Lua | moon |
| `shield` | Shield | Escudo | shield |
| `compass` | Compass | Bússola | compass |
| `rocket` | Rocket | Foguete | rocket |
| `hexagon` | Hexagon | Hexágono | hexagon |
| `waves` | Waves | Ondas | waves |
| `mountain` | Mountain | Montanha | mountain |
| `star` | Star | Estrela | star |
| `flame` | Flame | Chama | flame |
| `crown` | Crown | Coroa | crown |
| `globe` | Globe | Globo | globe |
| `anchor` | Anchor | Âncora | anchor |
| `diamond` | Diamond | Diamante | diamond |
| `atom` | Atom | Átomo | atom |
| `droplet` | Droplet | Gota | droplet |
| `feather` | Feather | Pena | feather |
| `spark` | Spark | Brilho | sparkles |
| `key` | Key | Chave | key |
| `paw` | Paw | Pata | paw |

## Palettes

Light primary has >= 4.5:1 contrast with white text; dark primary is lighter so it stands out on dark surfaces
(Mantine `autoContrast` picks dark text for it). Shade 6 of the generated scale is the light color, shade 5 the dark one.

| Id (EN / pt-BR) | Light primary | Dark primary | Light accent | Dark accent | Header light / dark | Navbar light / dark |
|---|---|---|---|---|---|---|
| `olympus` Olympus / Olympus | `#1971c2` | `#4dabf7` | `#9c36b5` | `#da77f2` | page surface | page surface |
| `forest` Forest / Floresta | `#237a36` | `#69db7c` | `#0b7285` | `#3bc9db` | `#eaf5ec` / `#13261a` | `#f3faf4` / `#0f1d15` |
| `sunset` Sunset / Pôr do sol | `#c2410c` | `#ff922b` | `#c2255c` | `#f783ac` | `#fff1e6` / `#2e1a10` | `#fff8f1` / `#25150d` |
| `slate` Slate / Ardósia | `#3d5a80` | `#8fb0d9` | `#0c8599` | `#66d9e8` | `#e9edf2` / `#1a2029` | `#f3f5f8` / `#141a22` |
| `ocean` Ocean / Oceano | `#0b7285` | `#3bc9db` | `#364fc7` | `#91a7ff` | `#e3f6f8` / `#102428` | `#f2fbfc` / `#0c1c1e` |
| `amber` Amber / Âmbar | `#ad4e00` | `#fcc419` | `#862e9c` | `#e599f7` | `#fff4e0` / `#2a1e0c` | `#fffaf2` / `#21180a` |
| `violet` Violet / Violeta | `#6741d9` | `#b197fc` | `#087f5b` | `#63e6be` | `#f3eefe` / `#1b1428` | `#f8f5ff` / `#15101f` |
| `crimson` Crimson / Carmesim | `#b42318` | `#ff6b6b` | `#ad4e00` | `#fcc419` | `#fdecea` / `#2a1212` | `#fff6f5` / `#210e0e` |
