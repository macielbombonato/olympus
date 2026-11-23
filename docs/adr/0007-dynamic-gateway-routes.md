# ADR 0007 — Rotas dinâmicas no gateway a partir do registry

- **Status:** aceita

## Decisão

- **Rotas estáticas da plataforma:** `/api/auth/**`, `/api/registry/**` e `/api/core/**` têm o prefixo removido e seguem para o serviço correspondente.
- **Rotas dinâmicas de módulos:**
  - O `gateway` consulta `registry-service /internal/routes` a cada `OLYMPUS_ROUTES_REFRESH` (padrão `PT10S`) usando `X-Internal-Key`.
  - Cada módulo habilitado gera a rota `module:<key>`: `/api/modules/<routePrefix>/**` → `<baseUrl>/**`.
  - Mudanças disparam `RefreshRoutesEvent` sem reinício do container; se o `registry-service` ficar fora do ar, o último snapshot válido é preservado.
  - `POST /gateway/routes/refresh` (`X-Internal-Key`) força recarga imediata.
- **Borda autenticada:** `ModuleAuthFilter` exige JWT válido em rotas de módulos, exceto nos `publicPaths` declarados no manifest.
- **Proteção interna:** `InternalPathBlockFilter` retorna `404` para `/internal/**` e `/actuator/**` atrás de qualquer rota pública e remove qualquer `X-Internal-Key` enviado pelo cliente.
- **Cabeçalhos encaminhados:** `server.forward-headers-strategy=framework` honra `X-Forwarded-*`, mantendo origem única atrás do nginx/Ingress.

## Consequências

- Registrar, habilitar ou desabilitar módulos aplica automaticamente em segundos sem restart.
- O `registry-service` não participa do caminho crítico das requisições em runtime.
