# ADR 0005 — Token design and signing-key management

- Status: accepted

## Decision

- **Access token:** a JWT signed with RS256 (Nimbus). The public keys are published at `/.well-known/jwks.json` (via the gateway: `/api/auth/.well-known/jwks.json`), with a `kid` per key.
- **Refresh token:**
  - An opaque random value; only its SHA-256 hash is stored.
  - Default lifetime 7 days.
  - Each use rotates it: the old token is consumed and a new one issued in the same *family*.
  - Presenting a consumed token again (reuse) revokes the whole family and returns 401. That revocation is committed even though the request fails (`noRollbackFor`).
  - Logout revokes the presented family.
- **Passwords:** BCrypt, strength 12. Password reset tokens are single-use, stored hashed, and expire.
- **Signing key resolution order:**
  1. `OLYMPUS_JWT_PRIVATE_KEY` (PKCS#8 PEM, recommended in every shared environment).
  2. Otherwise, the active row of the `signing_key` table. On first boot a 2048-bit key is generated at startup and stored. This is a development convenience: every replica then shares one key without extra setup.
- **Secrets at rest:** tenant SMTP passwords use AES-256-GCM with `OLYMPUS_ENCRYPTION_KEY`.
- **Startup guard:** with the `prod` profile, auth-service refuses to start when the root password, encryption key or internal key are missing or still the documented dev defaults. Outside `prod` it logs a warning and uses the dev defaults from `.env.example`.

## Rotation procedure

1. Generate a new key pair and set it in `OLYMPUS_JWT_PRIVATE_KEY`.
2. Roll out auth-service. New tokens carry the new `kid`. Verifiers see an unknown `kid` and refetch the JWKS.
3. Access tokens signed with the old key are now rejected (401). Refresh tokens are opaque and not signed, so they stay valid: clients refresh once and continue without logging in again.

The JWKS currently publishes only the active key. Publishing the previous public key during rotation, which would avoid that one 401, is a planned improvement.

## Consequences

- Verifiers (gateway, services, modules) need only the JWKS URL; they cache keys and refetch on unknown `kid`.
- No external IdP (Keycloak etc.) to operate. The trade-off: we own token hygiene, covered by the unit tests for `JwtService`, `RefreshTokenService` and `PermissionResolver`.
