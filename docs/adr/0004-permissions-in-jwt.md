# ADR 0004 — Permissões efetivas embarcadas no JWT de acesso

- **Status:** aceita

## Contexto

Permissões podem ser atribuídas a **grupos** ou **diretamente a usuários**. O conjunto efetivo é a união das permissões diretas com as permissões de todos os grupos **ativos** do usuário (ou bypass total via `root`). Todos os serviços da plataforma e módulos externos precisam autorizar requisições sem criar gargalo em chamadas remotas ao `auth-service`.

## Decisão

O `auth-service` calcula o conjunto efetivo (`PermissionResolver`) ao emitir o JWT de acesso e o embute no token RS256:

| Claim | Significado |
| --- | --- |
| `perms` | Lista ordenada de chaves efetivas de permissão (core + módulos) |
| `root` | `true` para `rootuser` / `Root Group` (ignora verificação de permissões, nunca de tenant) |
| `groups` | Nomes dos grupos ativos (informativo) |
| `tenant`, `tid` | Chave e UUID do tenant da sessão |
| `sub`, `username`, `name`, `email`, `locale` | Identidade do usuário |
| `iss=olympus`, `aud=olympus`, `exp`, `iat`, `jti` | Claims padrão de validação |

## Alternativas e propagação

- Consulta por requisição (introspecção) adicionaria latência e ponto único de falha para todo módulo; cache distribuído traria a mesma janela de atraso.
- Com TTL curto do token de acesso (`OLYMPUS_ACCESS_TOKEN_TTL`, padrão 15 min) e refresh proativo no frontend, alterações de permissão propagam em minutos.
- Alterações críticas (bloquear usuário, trocar senha, mover de tenant ou bloquear tenant) revogam imediatamente os refresh tokens.

## Consequências

- Módulos autorizam requisições de forma 100% stateless validando a assinatura via JWKS.
- Trava contra escalação: usuários não-root só podem conceder permissões que já detêm.
