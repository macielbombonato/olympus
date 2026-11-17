# ADR 0004 — Effective permissions embedded in the access token

- Status: accepted

## Context

Permissions can be granted to groups **or** directly to users. The effective set is the union:
direct grants plus grants from every *active* group the user belongs to. Membership in an active
root group (or the user's own `root` flag) grants full bypass. Every service and every module must
authorize requests. They need either the effective set itself or a way to ask for it.

## Decision

`auth-service` resolves the effective set (`PermissionResolver`) when it issues a token. It embeds
the result in the RS256 access token:

| Claim | Meaning |
|---|---|
| `perms` | Effective permission keys (core + module permissions), sorted |
| `root` | `true` for root users → bypasses every check |
| `groups` | Active group names (informational) |
| `tenant`, `tid` | Tenant key and id |
| `sub`, `username`, `name`, `email`, `locale` | Identity |
| `iss=olympus`, `aud=olympus`, `exp`, `iat`, `jti` | Standard |

Services validate the token locally against the JWKS and check `@perm.has('X')`. `olympus-common`
does this for platform services; modules can use any JWT library.

## Alternatives

- **Lookup per request** (introspection or `/permissions?user=`):
  - Pro: always fresh.
  - Con: adds a network hop and a hard runtime dependency on auth for every call in every module.
  - Con: needs caching, which reintroduces staleness anyway.
- **Hybrid** (roles in the token, a lookup for fine-grained checks): more complex for module authors, for little gain at this scale.

## Propagation and staleness

- Access tokens are short-lived (`OLYMPUS_ACCESS_TOKEN_TTL`, default 15 min). Every refresh re-resolves permissions, so grants and revocations take effect at the next refresh at the latest.
- The UI refreshes proactively before expiry, so in practice changes appear within minutes.
- Security-sensitive changes act immediately:
  - Locking a user or changing their password revokes all of their refresh tokens.
  - Locking a tenant blocks refresh for its users.
- Token size grows with the number of permissions. Keys are short, and the expected size (tens of permissions) is far below header limits.

## Consequences

- Modules stay simple and stateless: validate the signature, read `perms`/`root`.
- Escalation guard: a non-root user can only grant (to groups or users) permissions they hold themselves; `MODULE_MANAGE`/tenant administration stay with admins.
