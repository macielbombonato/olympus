# ADR 0003 — UI de módulos: `iframe` + `postMessage` vs Module Federation

- **Status:** aceita

## Contexto

Módulos são cadastrados dinamicamente em tempo de execução. O shell frontend não conhece seus componentes no momento do build. É necessário renderizar telas de módulos dentro do console sem rebuild nem redeploy do `frontend`.

## Comparativo de alternativas

| Critério | **`iframe` + `postMessage`** | **Module Federation** |
| --- | --- | --- |
| Stack do módulo | Qualquer HTML/JS (JS puro, React, Vue, Angular, SSR) | Exige bundler compatível e alinhamento fino de versões singleton (React/Mantine) |
| Acoplamento ao shell | Apenas contrato de mensagens (`docs/api-contract.md`) | Atualização do shell pode quebrar módulos remotos |
| Isolamento | Documento separado: CSS, globais e erros ficam contidos | Mesmo DOM/JS realm do shell |
| Aparência | Módulo estiliza a si mesmo com `colorScheme` e `locale` recebidos | Nativos ao shell |
| Registro dinâmico | Apenas URL (`uiUrl`) no manifest | Exige remoteEntry JS + loader |

## Decisão

Adotar **`iframe` + ponte `postMessage`**:
- O gateway expõe a UI do módulo na mesma origem (`/api/modules/<prefix>/ui/...`), dispensando configuração complexa de CORS.
- Fluxo da ponte: módulo envia `olympus:ready` → host responde com `olympus:context` (JWT, usuário, locale, esquema claro/escuro, `apiBase`, rota) → módulo pode solicitar `olympus:token-request`, `olympus:navigate` e `olympus:notify`.
- O host valida estritamente `event.source` e `event.origin`.

## Consequências

- Autores de módulos têm liberdade total de stack na UI.
- O módulo deve permitir enquadramento `SAMEORIGIN` (`X-Frame-Options: SAMEORIGIN` / `frame-ancestors 'self'`), já garantido automaticamente pelo `olympus-module-sdk`.
- Como `allow-same-origin allow-scripts` compartilha a origem atrás do gateway, **cadastre apenas módulos confiáveis**.
