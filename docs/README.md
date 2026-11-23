# Documentação técnica do Olympus

Índice central de toda a documentação de arquitetura, operação, SDK e desenvolvimento de módulos da plataforma Olympus.

## Guias principais

| Documento | Público-alvo | Conteúdo |
| --- | --- | --- |
| [**module-authoring.md**](module-authoring.md) | Desenvolvedores de módulos / agentes de IA | Passo a passo do zero até aparecer no menu, regras obrigatórias, manutenção, migração, troubleshooting, checklist e prompt pronto para IA |
| [**sdk.md**](sdk.md) | Desenvolvedores de módulos Java/Spring | Referência completa de todas as classes, anotações, auto-configurações, auditoria, propagação assíncrona de tenant e helpers de teste do `olympus-module-sdk` |
| [**api-contract.md**](api-contract.md) | Backend / Frontend / Módulos | Contrato HTTP pelo gateway, claims JWT, `problem+json`, paginação, endpoints de `auth`, `registry`, `core` e protocolo `postMessage` do iframe |
| [**configuration.md**](configuration.md) | DevOps / Plataforma | Todas as variáveis de ambiente 12-factor, portas padrão e comportamento em perfil `prod` |
| [**branding.md**](branding.md) | Plataforma / Frontend | Marca visual por tenant: nome da aplicação, 8 paletas claro/escuro, 24 ícones, favicon dinâmico e migrations |
| [**quality-security.md**](quality-security.md) | Engenharia / AppSec | Gate de cobertura (90% linhas / 80% branches), SonarQube, scans build-time, Docker `SECURITY_SCAN`, runtime DAST e triagem |
| [**feature-parity.md**](feature-parity.md) | Arquitetura / Produto | Inventário completo de funcionalidades migradas do Apolo para o Olympus |
| [**backup-restore.md**](backup-restore.md) | Administradores / DevOps / Módulos | Backup e restauração de toda a plataforma pela UI (**Administração → Configurações**, `/settings`), formato do arquivo, segurança, runbook de cluster efêmero (90 dias), automação e contrato de backup dos módulos |

## Registros de Decisão Arquitetural (`docs/adr/`)

| ADR | Decisão | Status |
| --- | --- | --- |
| [0001](adr/0001-microservices-and-build-layout.md) | Microsserviços e layout de build Maven multi-módulo | Aceita |
| [0002](adr/0002-frontend-stack.md) | Frontend: React 19 + Vite + TypeScript + Mantine | Aceita |
| [0003](adr/0003-module-ui-iframe-vs-module-federation.md) | UI de módulos com iframe + `postMessage` (em vez de Module Federation) | Aceita |
| [0004](adr/0004-permissions-in-jwt.md) | Permissões efetivas embarcadas no JWT de acesso | Aceita |
| [0005](adr/0005-tokens-and-key-management.md) | Design de tokens RS256/refresh e gestão de chaves | Aceita |
| [0006](adr/0006-database-per-service.md) | PostgreSQL com banco por serviço e migrations Flyway | Aceita |
| [0007](adr/0007-dynamic-gateway-routes.md) | Rotas dinâmicas no gateway a partir do `registry-service` | Aceita |
| [0008](adr/0008-independent-module-repos-and-startup.md) | Repositórios e Compose independentes para cada módulo | Aceita |
| [0009](adr/0009-module-sdk-db-per-module-tenant-isolation.md) | `olympus-module-sdk`, banco por módulo e isolamento de tenant obrigatório | Aceita |
| [0010](adr/0010-quality-gates-sonarqube-and-security-scanning.md) | Gates de qualidade, SonarQube e varreduras de segurança | Aceita |
| [0011](adr/0011-sdk-github-distribution-latest-and-semver.md) | Distribuição do SDK via GitHub Packages (`latest` + SemVer derivado de commits) | Aceita |
| [0012](adr/0012-platform-backup-restore.md) | Backup e restauração lógicos da plataforma orquestrados pelo `core-service` | Aceita |
