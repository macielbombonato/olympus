# ADR 0003 — Module UIs: iframe + postMessage bridge (not Module Federation)

- Status: accepted

## Context

A registered module may contribute screens. The admin registers it at runtime, so the shell can't
know a module's UI at build time. We need a way to mount remote UIs without redeploying the shell.

## Options

| | **iframe + postMessage** | **Module Federation (remote entry)** |
|---|---|---|
| Module tech stack | Anything that produces HTML (vanilla JS, Vue, Angular, server-rendered pages) | Must be built with a compatible bundler (Webpack/Rspack/Vite federation plugin) and agree on shared React/Mantine versions |
| Coupling to the shell | Only the message contract (`docs/api-contract.md`) | Shared singleton versions; a shell upgrade can break modules at runtime |
| Isolation | Separate document: CSS, globals and crashes are contained; `sandbox` attribute | Same JS realm and DOM: a module can break the shell, leak styles, read shell state |
| Look & feel | Module styles itself; shell sends theme (`colorScheme`) and locale | Native: modules can use shell components directly |
| UX limits | No overlays outside the frame; deep links via `olympus:navigate`; height managed by host | Seamless: modals, drawers, shared routing |
| Runtime registration | Just a URL (`uiUrl`) in the registry | Needs a remote entry URL and a loader; still dynamic, but version negotiation is fragile |
| Security | Same-origin through the gateway; host pins source window and origin | Full trust: a module runs as the shell |

## Decision

Use **iframes**:

- Each module's `uiUrl` is served through the gateway on the shell origin (`/api/modules/<prefix>/ui/...`). Modules therefore need no CORS setup, and the iframe can use the gateway with the token it receives.
- The bridge works like this:
  1. The module posts `olympus:ready`.
  2. The host replies with `olympus:context`: access token, user, locale, colour scheme, API base and path.
  3. Afterwards the module may send `olympus:token-request` (to get a fresh token), `olympus:navigate` and `olympus:notify`.
- The host only accepts messages from the iframe's window *and* origin.
- The sidebar menu and labels come from the module manifest (`menu`, `i18n`). Module i18n bundles are registered as their own i18next namespace (`moduleKey`).

## Consequences

- Module authors are free to choose any stack. The example module uses plain JavaScript.
- Module responses must allow same-origin framing (`X-Frame-Options: SAMEORIGIN` / `frame-ancestors 'self'`). Spring Security's default `DENY` blocks the iframe; see the example module's `SecurityConfig`.
- `sandbox="allow-scripts allow-same-origin ..."` on a same-origin frame is not a hard security boundary. **Only register modules you trust.** Hard isolation would require serving module UIs from a separate origin, at the cost of CORS and cookie/token plumbing.
- Module Federation remains possible later, as a second kind of UI entry, for first-party modules that need a native look.
