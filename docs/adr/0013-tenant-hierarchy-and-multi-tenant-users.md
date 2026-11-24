# ADR 0013 — Hierarquia de tenants (mestre/filho) e usuários com acesso a vários tenants

- Status: aceito
- Relacionadas: [ADR 0004](0004-permissions-in-jwt.md) (permissões no JWT), [ADR 0005](0005-tokens-and-key-management.md)
  (tokens), [ADR 0009](0009-module-sdk-db-per-module-tenant-isolation.md) (isolamento por tenant), [ADR 0012](0012-platform-backup-restore.md) (backup)
- Guia: [`docs/tenants.md`](../tenants.md)

## Contexto

Um usuário precisava trabalhar em mais de um tenant sem ter `TENANT_MANAGER` (que dá todos), e organizações precisavam
agrupar tenants (mestre com filhos) para conceder e bloquear em bloco — sem quebrar o isolamento: o token continua
carregando **um** tenant ativo, e serviços/módulos confiam nele.

## Decisão

- Manter `app_user.tenant_id` (principal) e criar `user_tenant` (N:N) com o principal sempre incluído; backfill na `V4`.
- `tenant.parent_tenant_id` opcional (FK diferida, check contra auto-referência), profundidade ilimitada, ciclos
  rejeitados na escrita e tratados como bloqueados se aparecerem nos dados.
- **Status efetivo calculado**, nunca gravado nos filhos.
- Uma única regra no backend (`TenantAccessService`) para login, refresh, troca, reemissão, `/me` e `/me/tenants`;
  o frontend não reimplementa a regra.
- Tenant bloqueado nunca recebe token: por isso gateway, SDK e módulos ficam como estão (SDK sem nova versão).
- Root/`TENANT_MANAGER` continuam vendo todos os tenants efetivamente ativos; permissões/grupos continuam da plataforma.

## Alternativas rejeitadas

| Opção | Motivo |
| --- | --- |
| Lista de tenants no JWT e filtro multi-tenant nos serviços | abriria acesso cruzado em consultas; exigiria mudar SDK e módulos |
| Gravar `LOCKED` nos filhos ao bloquear o mestre | perderia o status próprio dos filhos ao desbloquear |
| Permissões por tenant | escopo maior; mantido o modelo atual (permissões da plataforma) |
| Validar status do tenant no gateway a cada requisição | custo por requisição; TTL curto (15 min) + revogação de refresh + `401` em `/me` bastam |

## Consequências

- Access tokens já emitidos valem até o TTL após revogação; `/me` recusa na hora.
- Administração de usuários continua pelo tenant principal.
- Backups antigos continuam restauráveis (hook de backfill de `user_tenant`).
