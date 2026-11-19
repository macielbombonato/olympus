# Branding

Branding of the Olympus shell (not the plugin modules) belongs to the **tenant**. Each tenant has its own application
name and color palette; there is no platform-wide branding setting.

## What is configurable (per tenant)

| Setting | Where it shows | Limits |
|---|---|---|
| Application name (`appName`) | Header logo, sign-in page, `document.title` (`{Page} · {Name}` on inner pages, `{Name}` alone otherwise) | 1–40 characters, trimmed, no control characters. Default `Olympus` |
| Color palette (`paletteId`) | Primary / accent colors, header and side-navigation tint, in **both** light and dark schemes | One of `olympus`, `forest`, `sunset`, `slate`. Default `olympus` |

The palette is the only color source of the shell (there is no separate tenant theme color). The light/dark toggle in
the header is a personal preference of each user and does not depend on the tenant.

## Where to change it

**Administration → Tenants** (`/tenants`):

- **New tenant** → tab **Branding** → type the application name, click a palette card → **Save** (`TENANT_CREATE`).
- Row menu **Edit** → tab **Branding** → change name / palette → **Save** (`TENANT_EDIT`).

`rootuser` and members of a Root group always have these permissions. Saving the tenant you are signed into re-brands
your shell at once; other users of that tenant see it on their next `me` refresh / page load. The old `/branding`
route redirects to `/tenants`.

## Which branding is shown

| Situation | Branding |
|---|---|
| Signed in | The session tenant (`Me.tenant.appName` / `paletteId`) |
| Tenant switch (header tenant menu or Tenants page) | The new tenant, immediately (the new `TokenResponse.user` carries it); nothing of the previous tenant is kept |
| Reloading a signed-in tab | The last session tenant's branding (local cache) until the session resumes, then `me` |
| Sign-in page with a tenant key typed (Advanced) | That tenant; unknown or locked key → default tenant (and "tenant not found") |
| Sign-in page without a key / after logout | The default tenant (`OLYMPUS_DEFAULT_TENANT`, `default`) |

## API (auth-service, via the gateway at `/api/auth`)

| Method | Path | Access |
|---|---|---|
| `GET` | `/api/auth/tenants/public/branding[?tenant={key}]` | **Public** (no token): `{ "appName", "paletteId" }` of the tenant `key`, or of the default tenant without `tenant`; `404` for an unknown or locked tenant |
| `POST` | `/api/auth/tenants` | `TENANT_CREATE`; body includes optional `appName`, `paletteId` (defaults `Olympus` / `olympus`) |
| `PUT` | `/api/auth/tenants/{id}` | `TENANT_EDIT`; blank / omitted `appName` or `paletteId` keep the current value; `400` for an invalid name or unknown palette; audited with the branding values |

`Tenant` and `Me.tenant` responses carry `appName` and `paletteId`. The public read is under auth-service's existing
`/tenants/public/**` public path and exposes nothing else; the gateway does not authenticate platform routes, so no
gateway change is needed. Columns `tenant.app_name` / `tenant.palette_id` come from migration
`V2__tenant_branding.sql`, which also mapped the former `theme` color to the closest palette and dropped it.

The former platform-wide setting is gone: core-service `GET/PUT /api/core/branding` and table `branding` were removed
(`V3__drop_branding.sql`), as was the `BRANDING_MANAGE` permission (stale grants deleted by the auth migration).

Adding a palette: add its id to `TenantBranding.PALETTE_IDS` and to the `tenant_palette_ck` check (new auth-service
migration), to `PALETTES` / `PALETTE_IDS` (`frontend/src/branding/palettes.ts`) plus its labels in
`i18n/locales/*/branding.json`. `palettes.test.ts` enforces contrast for every palette.

## Palettes

Light primary has >= 4.5:1 contrast with white text; dark primary is lighter so it stands out on dark surfaces
(Mantine `autoContrast` picks dark text for it). Shade 6 of the generated scale is the light color, shade 5 the dark one.

| Id (EN / pt-BR) | Light primary | Dark primary | Light accent | Dark accent | Header light / dark | Navbar light / dark |
|---|---|---|---|---|---|---|
| `olympus` Olympus / Olympus | `#1971c2` | `#4dabf7` | `#9c36b5` | `#da77f2` | page surface | page surface |
| `forest` Forest / Floresta | `#237a36` | `#69db7c` | `#0b7285` | `#3bc9db` | `#eaf5ec` / `#13261a` | `#f3faf4` / `#0f1d15` |
| `sunset` Sunset / Pôr do sol | `#c2410c` | `#ff922b` | `#c2255c` | `#f783ac` | `#fff1e6` / `#2e1a10` | `#fff8f1` / `#25150d` |
| `slate` Slate / Ardósia | `#3d5a80` | `#8fb0d9` | `#0c8599` | `#66d9e8` | `#e9edf2` / `#1a2029` | `#f3f5f8` / `#141a22` |
