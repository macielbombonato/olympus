# Branding

The Olympus shell (not the plugin modules) can be re-branded at runtime by a platform administrator.

## What is configurable

| Setting | Where it shows | Limits |
|---|---|---|
| Application name | Header logo, sign-in page, `document.title` (`{Page} · {Name}` on inner pages, `{Name}` alone otherwise) | 1–40 characters, trimmed, no control characters. Default `Olympus` |
| Color palette | Primary / accent colors, header and side-navigation tint, in **both** light and dark schemes | One of `olympus`, `forest`, `sunset`, `slate`. Default `olympus` |

The light/dark toggle in the header is independent of the palette.

## Where to change it

Sign in as a user with `BRANDING_MANAGE` (`rootuser` and members of a Root group always have it), then open
**Platform → Branding** in the side navigation (`/branding`), edit the name, click a palette card and press
**Save branding**. The change applies to every user on their next page load (and immediately for the admin who saved).

## API (core-service, via the gateway at `/api/core`)

| Method | Path | Access |
|---|---|---|
| `GET` | `/api/core/branding` | **Public** (no token): returns only `{ "appName", "paletteId" }`, so the login page and tab title are branded before sign-in |
| `PUT` | `/api/core/branding` | `BRANDING_MANAGE`; body `{ "appName", "paletteId" }`; `400` for an invalid name or unknown palette; audited |

Only that single `GET` is public: core-service lists it under `olympus.public-get-paths` (GET only), so
`PUT /branding` and every other core endpoint still require a bearer token. The gateway does not authenticate platform
routes, so no gateway change is needed. Data lives in table `branding` (single row, migration `V2__branding.sql`).

Adding a palette: add its id to `BrandingPalettes.IDS` (core-service) and to `PALETTES` / `PALETTE_IDS`
(`frontend/src/branding/palettes.ts`) plus its labels in `i18n/locales/*/branding.json`. `palettes.test.ts` enforces
contrast for every palette.

## Palettes

Light primary has >= 4.5:1 contrast with white text; dark primary is lighter so it stands out on dark surfaces
(Mantine `autoContrast` picks dark text for it). Shade 6 of the generated scale is the light color, shade 5 the dark one.

| Id (EN / pt-BR) | Light primary | Dark primary | Light accent | Dark accent | Header light / dark | Navbar light / dark |
|---|---|---|---|---|---|---|
| `olympus` Olympus / Olympus | `#1971c2` | `#4dabf7` | `#9c36b5` | `#da77f2` | page surface | page surface |
| `forest` Forest / Floresta | `#237a36` | `#69db7c` | `#0b7285` | `#3bc9db` | `#eaf5ec` / `#13261a` | `#f3faf4` / `#0f1d15` |
| `sunset` Sunset / Pôr do sol | `#c2410c` | `#ff922b` | `#c2255c` | `#f783ac` | `#fff1e6` / `#2e1a10` | `#fff8f1` / `#25150d` |
| `slate` Slate / Ardósia | `#3d5a80` | `#8fb0d9` | `#0c8599` | `#66d9e8` | `#e9edf2` / `#1a2029` | `#f3f5f8` / `#141a22` |

A tenant that picked its own theme color (anything other than the default `blue`) keeps that color as the shell's
primary; the rest of the palette (accent, header and navbar tint) still applies.
