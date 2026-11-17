# ADR 0002 — Frontend: React + Vite + TypeScript with Mantine

- Status: accepted

## Context

The admin console replaces Apolo's AngularJS + Bootstrap UI. It needs:

- Data-heavy admin screens: tables, forms, modals.
- A responsive layout with a collapsible sidebar.
- Light/dark themes, plus per-tenant colour.
- i18n, including bundles shipped by modules.
- A host for module UIs.

It is an authenticated SPA behind a gateway; SEO and server rendering are irrelevant.

## Decision

- React 19 + Vite + TypeScript, react-router 7, TanStack Query, axios, react-i18next.
- Component library: **Mantine**.
  - It ships everything an admin console needs in one coherent kit: AppShell, forms, modals, notifications, dates, spotlight-style menus.
  - Theming is built in: a colour-scheme manager, CSS variables, and a per-tenant `primaryColor`.
  - Accessible defaults, no CSS-in-JS runtime cost (CSS modules), and good TypeScript types.

## Alternatives

| Option | Trade-off |
|---|---|
| MUI | Most popular, but Material look is hard to escape and the emotion runtime adds weight; data grid features we would want are in the paid tier. |
| Ant Design | Very complete for admin apps, but opinionated visual language and heavier bundle; theming per tenant is less direct. |
| shadcn/ui + Tailwind | Maximum control, but every component is copied in and maintained by us; slower to reach full admin coverage. |
| **Angular** | Batteries included (DI, forms, router) and familiar to Apolo's AngularJS heritage, but AngularJS → Angular is a rewrite anyway, and React has the larger ecosystem for module authors and remote-UI tooling. |
| **Vue 3** | Excellent DX and lighter, but smaller ecosystem of admin-grade component kits and fewer engineers on our side. |
| **Next.js** | Brings SSR/RSC and a Node server we do not need: the UI is a static bundle served by nginx behind the gateway; routing/auth are client-side and APIs live in Java services. |

## Consequences

- The frontend is a static build (nginx) with `/api` proxied to the gateway; no Node runtime in production.
- Module UIs are independent of this stack (see ADR 0003), so choosing React does not constrain module authors.
