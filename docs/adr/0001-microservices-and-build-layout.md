# ADR 0001 — Microservices and a single Maven multi-module build

- Status: accepted

## Context

Apolo was a monolith: one WAR with every concern (auth, tenants, files, audit, UI rendering).
Olympus has to be pluggable: third-party modules join and leave at runtime, and the platform itself
should scale and deploy per concern.

## Decision

- Split the platform into four Spring Boot 3 / Java 21 services:
  - `auth-service`: identity, tenants, groups, tokens, JWKS.
  - `registry-service`: module catalog, manifests, health, permission catalog.
  - `core-service`: audit trail, files, custom fields.
  - `gateway`: Spring Cloud Gateway, the single public entry point.
- Build them from one Maven reactor:
  - `olympus-parent` (root `pom.xml`) pins Spring Boot, Spring Cloud and plugin versions.
  - `platform/olympus-common` is a small auto-configured library. It carries the JWT → principal mapping, `@perm` checks, the internal-key filter, problem details and the audit publisher.
- Each service is its own artifact and its own image (`docker/service.Dockerfile` with `--build-arg SERVICE=`).
- Modules live outside the reactor (in their own repositories). The module template `templates/module` uses `spring-boot-starter-parent` and does not depend on `olympus-common`, which proves that a module only needs the public contract: JWKS, claims, manifest. It does not need our code.

## Alternatives

| Option | Why not |
|---|---|
| Gradle multi-project | Equivalent capability; Maven matches the original project and the team's tooling. |
| One repository per service | Atomic cross-service changes (contract + implementation) become multi-PR; overkill at this size. |
| Modular monolith | Simpler to run, but modules could not be deployed, scaled or written in other stacks independently, which is the point of the platform. |

## Consequences

- `mvn verify` at the root builds and tests everything. A service can be built alone with `-pl services/<name> -am`.
- Shared code is kept deliberately thin (no shared entities or DTOs) so services can evolve independently.
- More moving parts at runtime, mitigated by Docker Compose (local) and Kustomize (cluster).
