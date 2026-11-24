# Tenants: hierarquia mestre/filho e acesso de um usuário a vários tenants

Decisão e alternativas: [ADR 0013](adr/0013-tenant-hierarchy-and-multi-tenant-users.md). Contrato HTTP:
[api-contract.md](api-contract.md). Backup: [backup-restore.md](backup-restore.md).

## Modelo

```mermaid
erDiagram
    TENANT ||--o{ TENANT : "mestre de (parent_tenant_id, opcional)"
    TENANT ||--o{ APP_USER : "tenant principal (tenant_id)"
    APP_USER ||--o{ USER_TENANT : "autorizado em"
    TENANT ||--o{ USER_TENANT : ""
```

- **Tenant principal** (`app_user.tenant_id`): continua existindo; é onde o login sem `tenant` entra e onde o usuário é
  administrado (a lista de usuários segue filtrada pelo tenant principal).
- **Tenants autorizados** (`user_tenant`, N:N): o principal está **sempre** incluído (a migração `V4` fez o backfill
  dos usuários existentes).
- **Tenant mestre** (`tenant.parent_tenant_id`, opcional): profundidade ilimitada; ciclos, auto-referência, mestre
  inexistente e mestre no tenant padrão são rejeitados (`400`). Mestre com filhos não pode ser excluído (`409`).

## Regras (centralizadas em `TenantAccessService`, auth-service)

```
acessíveis = efetivamente ativos ∩ (root ou TENANT_MANAGER ? todos
                                    : autorizados diretamente ∪ descendentes deles)
```

- Herança só desce: acesso ao mestre dá acesso aos filhos (e netos); acesso só a um filho **não** dá o mestre nem os
  irmãos.
- **Status efetivo**: um tenant está efetivamente ativo quando ele e todos os mestres estão `ACTIVE`. Bloquear um
  mestre bloqueia a subárvore **sem gravar nada nos filhos**; desbloquear restaura o status próprio de cada filho
  (um filho bloqueado por conta própria continua bloqueado). Bloquear um filho não afeta o mestre nem irmãos.
- Login, refresh, troca de tenant, reemissão de sessão, `GET /me` e `GET /me/tenants` passam todos por essa regra; o
  frontend só exibe o que `GET /me/tenants` devolve (seletor do cabeçalho) e `GET /tenants/all` (seletores de
  administração, só efetivamente ativos).
- Root e `TENANT_MANAGER` entram em qualquer tenant efetivamente ativo, mas **o isolamento continua**: o token carrega
  um único tenant ativo (`tenant`/`tid`) e serviços/módulos/SDK filtram por ele.
- **Permissões e grupos são da plataforma**: valem em todos os tenants acessíveis do usuário (não há permissão por
  tenant).

## Revogação e bloqueio

| Evento | Efeito |
| --- | --- |
| Tenant removido dos autorizados do usuário | todos os refresh tokens do usuário são revogados (`TENANT_ACCESS` auditado) |
| Mestre (ou tenant) bloqueado | refresh tokens do tenant e de toda a subárvore são revogados |
| Tenant movido para baixo de um mestre bloqueado | refresh tokens da subárvore movida são revogados |
| Refresh para tenant não acessível | família revogada, `401`; o próximo login cai no tenant principal |
| `GET /me` com token de tenant não acessível | `401 Tenant access revoked` imediato (o frontend sai; módulos via `PlatformClient` também param) |
| Access token já emitido | segue válido até o TTL (15 min) nas chamadas que não consultam `/me` |

Tenants bloqueados (direta ou efetivamente) nunca recebem tokens novos, por isso gateway, módulos e SDK não mudaram.

## Administração

- **Usuários** (criar/editar): multi-seleção "Tenants autorizados adicionais" (só efetivamente ativos, em árvore); o
  principal aparece separado e é sempre mantido. Alterar exige `TENANT_LIST` + `TENANT_EDIT` (validado no backend).
- **Tenants**: campo "Tenant Mestre (opcional)" (exclui o próprio tenant e seus descendentes; desabilitado no tenant
  padrão), lista em ordem de árvore com recuo e coluna "Mestre", badge "Bloqueado pelo mestre", exclusão desabilitada
  para mestre com filhos e para o tenant padrão.
- **Cabeçalho**: o seletor aparece para qualquer usuário com mais de um tenant acessível; o branding troca ao trocar.
- O branding público pré-login responde `404` para tenants efetivamente bloqueados e não lista hierarquia.
