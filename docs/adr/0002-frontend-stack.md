# ADR 0002 — Frontend: React + Vite + TypeScript com Mantine

- **Status:** aceita

## Contexto

O console administrativo substitui a antiga UI AngularJS + Bootstrap do Apolo. Ele demanda telas densas (tabelas, modais, formulários), barra lateral retrátil, tema claro/escuro com cores por tenant, i18n (`en` / `pt-BR` + bundles de módulos) e hospedagem de UIs remotas. Como é uma SPA autenticada atrás do gateway, SEO e SSR não agregam valor.

## Decisão

- **React 19 + Vite 8 + TypeScript 5.9**, `react-router-dom` 7, `@tanstack/react-query` 5, `axios`, `react-i18next`.
- **Biblioteca de componentes:** **Mantine 9** (`core`, `hooks`, `form`, `notifications`, `modals`, `dates`, `@tabler/icons-react`).
  - Entrega todos os blocos administrativos em um único ecossistema coeso.
  - Suporte nativo a CSS variables e troca dinâmica de esquema claro/escuro e paleta primária por tenant sem runtime pesado de CSS-in-JS.

## Alternativas avaliadas

| Opção | Trade-off |
| --- | --- |
| MUI | Popular, porém acoplamento forte ao visual Material, runtime Emotion e data grids avançados pagos |
| Ant Design | Completo, porém linguagem visual opinativa e personalização de paleta por tenant menos direta |
| shadcn/ui + Tailwind | Controle máximo, porém maior custo de manutenção de componentes copiados no repositório |
| Angular / Vue 3 | Reescrita ocorreria de qualquer forma; React + Mantine ofereceu ecossistema mais produtivo e tipagem forte |
| Next.js | Traz SSR/RSC e servidor Node desnecessários quando a UI é um bundle estático servido por nginx atrás do gateway |

## Consequências

- O frontend gera apenas arquivos estáticos servidos por `nginx` (que também faz proxy de `/api/` para o gateway).
- Módulos são independentes da stack do shell (ADR 0003).
