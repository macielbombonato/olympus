# Guia completo do `olympus-module-sdk`

O artefato **`net.bombonato.olympus:olympus-module-sdk`** é a biblioteca padrão Spring Boot (starter auto-configurado via `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`) que todo módulo Olympus deve usar. Ele elimina código repetido de segurança, multi-tenancy, manifest, auditoria, cliente de plataforma, tratamento de erros e testes.

---

## Visão geral dos componentes

```mermaid
flowchart TB
  REQ["Requisição HTTP<br/>(Authorization: Bearer JWT)"]
  SEC["OlympusModuleSecurityAutoConfiguration<br/>Valida RS256 via JWKS, iss, aud + iframe SAMEORIGIN"]
  FIL["TenantContextFilter<br/>Abre TenantContext (tenantId + OlympusPrincipal)"]
  INT["RequiresPermissionInterceptor / @perm<br/>Autoriza método ou classe (403 se faltar permissão)"]
  SVC["Regra de negócio / JPA<br/>TenantScopedEntity + TenantScopeListener"]
  EXEC["Tarefas assíncronas<br/>TenantTaskDecorator / TenantContext.wrap / propagatingExecutor"]
  AUD["ModuleAuditRecorder<br/>Logs estruturados sem acoplamento interno"]
  PC["PlatformClient<br/>GET /me no auth-service com cache por token (30s)"]

  REQ --> SEC --> FIL --> INT --> SVC
  SVC --> EXEC
  SVC --> AUD
  SVC --> PC
```

### Mapa de pacotes do SDK

| Pacote | Principais classes / interfaces | Finalidade |
| --- | --- | --- |
| `sdk.autoconfigure` | `OlympusModuleAutoConfiguration`, `OlympusModuleSecurityAutoConfiguration`, `OlympusModuleJpaAutoConfiguration`, `OlympusModuleProperties`, `ModuleStartupLogger` | Auto-configuração zero-boilerplate, JWKS, Swagger/Actuator/Manifest públicos e log de registro |
| `sdk.security` | `OlympusPrincipal`, `CurrentUser`, `@RequiresPermission`, `PermissionChecker` (`@perm`), `EndpointPermissionVerifier`, `OlympusClaims` | Identidade autenticada, verificação de permissões (`AND` / `OR` com `any = true`) e falha de startup em endpoints desprotegidos |
| `sdk.tenant` | `TenantContext`, `TenantContextFilter`, `TenantTaskDecorator`, `TenantMissingException`, `CrossTenantAccessException` | Escopo de tenant na thread atual e propagação segura para `@Async`, `CompletableFuture` e executores |
| `sdk.persistence` | `TenantScopedEntity`, `TenantOwned`, `OlympusTenantIdentifierResolver`, `TenantScopeListener`, `TenantScopeVerifier`, `PlatformDatabaseGuard` | Discriminador `@TenantId` do Hibernate, carimbo automático de auditoria nas colunas da entidade e bloqueio contra bancos `olympus_*` |
| `sdk.manifest` | `ModuleManifest`, `ModuleManifestProvider`, `ModuleManifestController` | Builder fluente do manifest (inclui `capabilities` e o contrato `backup`) e exposição automática de `GET /.well-known/module-manifest` |
| `sdk.backup` | `BackupServiceToken` | Validação do token de serviço do backup da plataforma (`svc=olympus-backup`, `scope`, `aud module:<key>`) nos endpoints de export/import do módulo |
| `sdk.audit` | `ModuleAuditRecorder`, `ModuleAuditPublisher`, `LoggingModuleAuditPublisher`, `ModuleAuditEvent` | Registro estruturado de ações de negócio (sem expor `OLYMPUS_INTERNAL_KEY` ao módulo) |
| `sdk.platform` | `PlatformClient`, `HttpPlatformClient`, `TenantInfo`, `UserProfile`, `PlatformUnavailableException` | Consulta ao tenant atual e perfil do usuário no `auth-service /me` com cache por token |
| `sdk.web` | `ApiProblem`, `ModuleProblemAdvice`, `ProblemResponses`, `PageResponse<T>` | Erros padronizados em RFC 7807 (`application/problem+json`) e paginação padrão do Olympus |
| `sdk.testing` | `OlympusTestTokens`, `PrincipalClaims`, `TenantTestSupport` | Suporte de testes unitários e `@SpringBootTest` sem subir `auth-service` real |

---

## Instalação e configuração Maven

O template gerado por `scripts/new-module.sh` já vem configurado para consumir o SDK diretamente do **GitHub Packages** usando a versão `latest` por padrão (veja [ADR 0011](adr/0011-sdk-github-distribution-latest-and-semver.md)):

```xml
<properties>
    <olympus.sdk.version>latest</olympus.sdk.version>
    <olympus.sdk.repo>macielbombonato/olympus</olympus.sdk.repo>
</properties>

<repositories>
    <repository>
        <id>github</id>
        <url>https://maven.pkg.github.com/${olympus.sdk.repo}</url>
        <snapshots><enabled>false</enabled></snapshots>
        <releases><enabled>true</enabled><updatePolicy>always</updatePolicy></releases>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>net.bombonato.olympus</groupId>
        <artifactId>olympus-module-sdk</artifactId>
        <version>${olympus.sdk.version}</version>
    </dependency>
</dependencies>
```

> Em builds com `olympus.sdk.version=latest`, lembre-se de invalidar o cache local (`rm -rf ~/.m2/repository/net/bombonato/olympus/olympus-module-sdk/latest`) ou usar `-U` para buscar a publicação mais recente. Para fixar uma versão imutável em produção, use `-Dolympus.sdk.version=1.0.0`.

---

## Guia passo a passo por funcionalidade

### 1. Manifest do módulo (`sdk.manifest`)

Declare **exatamente um** bean `ModuleManifestProvider`. No boot, o SDK valida o formato da `key` (`^[a-z][a-z0-9-]{1,39}$`), o prefixo das permissões (`<KEY_UPPERCASE>_*`) e se todas as permissões citadas nos menus existem na lista `permissions`.

```java
@Component
public class BillingManifest implements ModuleManifestProvider {

    @Override
    public ModuleManifest manifest() {
        return ModuleManifest.builder("billing", "Faturamento", "1.0.0")
                .description("Gestão de faturas e cobranças")
                .routePrefix("billing") // opcional; padrão = key
                .ui("receipt")          // gera url: /api/modules/billing/ui/index.html
                .permission("BILLING_INVOICE_READ", "Listar e visualizar faturas")
                .permission("BILLING_INVOICE_WRITE", "Emitir e editar faturas")
                .permission("BILLING_INVOICE_APPROVE", "Aprovar faturas")
                .menu("Faturas", "menu.invoices", "invoices", "receipt", "BILLING_INVOICE_READ")
                // Menu visível a qualquer usuário autenticado do módulo (sem permissão específica):
                .menu("Resumo", "menu.summary", "summary", "chart-bar")
                // Ou com MenuItem completo e caminhos públicos extras:
                .publicPath("/public/webhook")
                .i18n("en", Map.of("menu", Map.of("invoices", "Invoices", "summary", "Summary")))
                .i18n("pt-BR", Map.of("menu", Map.of("invoices", "Faturas", "summary", "Resumo")))
                .build();
    }
}
```

Atalhos disponíveis no builder:
- `i18n(String locale, Map<String, Object> entries)` (pode ser chamado várias vezes para o mesmo idioma — os mapas são mesclados recursivamente)
- `i18nMessage(String locale, String key, String value)` e `i18nMessages(String locale, Map<String, ?> messages)`
- `hasPermission(String key)` e `hasI18nKey(String locale, String dottedKey)` para validações em testes.
- `capability(String)` declara uma capability opcional (`^[a-z][a-z0-9-]{1,39}$`; valores desconhecidos são ignorados pela plataforma).
- `backup()` / `backup(exportPath, importPath)` fazem o módulo participar do **backup da plataforma**: adicionam
  `capabilities: ["backup"]` e o objeto `backup` (padrão `/internal/olympus/backup/export` e `/import`). O `build()`
  falha se os caminhos não casarem com `^/internal/…`, contiverem `..`, forem iguais ou estiverem cobertos por
  `publicPaths`. `supportsBackup()` / `hasCapability(String)` ajudam nos testes, e o `ModuleStartupLogger` imprime a
  linha `Platform backup: <export> | <import>` (ou `not supported …`).

Manifests sem esses campos continuam válidos (o construtor legado de 11 argumentos do record foi mantido): o módulo só
fica fora do backup, com aviso na UI. Os endpoints em si (export/import NDJSON de todos os tenants) são do módulo — o
template traz a implementação de referência (`backup/TaskBackup` + `TaskBackupController`), e eles validam o token com
`BackupServiceToken.require(jwt, manifest, BackupServiceToken.SCOPE_EXPORT | SCOPE_IMPORT)`, que lança
`AccessDeniedException` (→ `403`) para token de usuário (inclusive root), escopo errado ou token de outro módulo.
Contrato completo: [backup-restore.md §9](backup-restore.md#9-contrato-de-backup-para-módulos).

### 2. Entidades multi-tenant e migrations Flyway (`sdk.persistence`)

Toda `@Entity` deve estender `TenantScopedEntity`. No startup, o `TenantScopeVerifier` **aborta a inicialização** se alguma entidade JPA não implementar `TenantOwned`, e o `PlatformDatabaseGuard` **aborta a inicialização** se o `DataSource` apontar para um banco `olympus_*` (ex.: `olympus_auth`, `olympus_registry`, `olympus_core`).

```java
@Entity
@Table(name = "invoice")
public class Invoice extends TenantScopedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 80)
    private String number;

    protected Invoice() {
    }
    // getters/setters...
}
```

Toda tabela deve incluir as colunas esperadas pelo `TenantScopedEntity` em sua migration Flyway:

```sql
CREATE TABLE invoice (
    id              UUID         PRIMARY KEY,
    tenant_id       UUID         NOT NULL,
    number          VARCHAR(80)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    created_by      UUID,
    created_by_name VARCHAR(200),
    updated_at      TIMESTAMPTZ  NOT NULL,
    updated_by      UUID
);

CREATE INDEX idx_invoice_tenant ON invoice (tenant_id);
```

> **Regra de ouro:** não há botão de desligar o filtro de tenant. Nunca escreva SQL nativo ou `JdbcTemplate` sem `WHERE tenant_id = :tenantId`. Mesmo em leituras por `findById`, o Hibernate acrescenta `AND tenant_id = ?` e qualquer acesso a registro de outro tenant resulta em `404 Not Found`.

### 3. Autenticação, usuário atual e permissões (`sdk.security`)

O `EndpointPermissionVerifier` falha o startup se algum endpoint fora de `publicPaths` não possuir `@RequiresPermission` ou `@PreAuthorize`, ou se referenciar uma chave de permissão não declarada no manifest.

```java
@RestController
@RequestMapping("/invoices")
@RequiresPermission("BILLING_INVOICE_READ") // protege todos os métodos da classe
public class InvoiceController {

    @GetMapping
    public PageResponse<InvoiceDto> list(Pageable pageable) {
        OlympusPrincipal user = CurrentUser.get();
        // user.tenantId(), user.tenantKey(), user.username(), user.root(), user.permissions()
        Page<InvoiceDto> page = service.list(pageable);
        return PageResponse.from(page); // { content, page, size, totalElements, totalPages }
    }

    @PostMapping
    @RequiresPermission({"BILLING_INVOICE_READ", "BILLING_INVOICE_WRITE"}) // exige TODAS (AND)
    public InvoiceDto create(@RequestBody CreateInvoiceRequest req) { ... }

    @GetMapping("/{id}/audit")
    @RequiresPermission(value = {"BILLING_INVOICE_READ", "BILLING_INVOICE_APPROVE"}, any = true) // exige QUALQUER UMA (OR)
    public List<String> viewAudit(@PathVariable UUID id) { ... }
}
```

Helpers estáticos úteis:
- `CurrentUser.get()` / `CurrentUser.find()` — obtém o `OlympusPrincipal` autenticado.
- `CurrentUser.has("PERM")` / `CurrentUser.hasAny("P1", "P2")` / `CurrentUser.isRoot()`.
- Em expressões SpEL (`@PreAuthorize`): `@perm.has('...')`, `@perm.any('A', 'B')`, `@perm.root()`.

### 4. Propagação de tenant em tarefas assíncronas e agendamentos (`sdk.tenant`)

Threads de `@Async`, `CompletableFuture`, schedulers (`@Scheduled`) ou pools customizados **não herdam** o `ThreadLocal` do filtro HTTP. O SDK resolve isso em três níveis:

1. **Automático para Spring `@Async`:** `OlympusModuleAutoConfiguration` registra `TenantTaskDecorator` automaticamente (se você não definir um `TaskDecorator` customizado).
2. **Envolvendo lambdas manualmente:**
   ```java
   Runnable task = TenantContext.wrap(() -> processInvoice(id));
   Supplier<Invoice> supplier = TenantContext.wrapSupplier(() -> repo.findById(id).orElseThrow());
   Callable<Integer> callable = TenantContext.wrapCallable(() -> recalcAll());
   Executor tenantExec = TenantContext.propagatingExecutor(myExecutor);
   ```
3. **Jobs em lote / cron executando em nome de um tenant:**
   ```java
   UUID tenantId = ...;
   TenantContext.runAs(tenantId, () -> billingJob.closeMonth());
   // Ou passando um principal completo:
   OlympusPrincipal systemPrincipal = ...;
   TenantContext.callAs(systemPrincipal, () -> invoiceService.generateRecurring());
   ```

### 5. Auditoria padronizada do módulo (`sdk.audit`)

Módulos externos não recebem a `OLYMPUS_INTERNAL_KEY` por segurança; por isso o SDK fornece `ModuleAuditRecorder` sobre a interface `ModuleAuditPublisher` (implementação padrão `LoggingModuleAuditPublisher`, substituível por um bean próprio caso queira enviar eventos para outro destino no futuro).

```java
@Service
public class InvoiceService {

    private final InvoiceRepository repo;
    private final ModuleAuditRecorder audit;

    public InvoiceService(InvoiceRepository repo, ModuleAuditRecorder audit) {
        this.repo = repo;
        this.audit = audit;
    }

    @Transactional
    public Invoice create(String number) {
        Invoice saved = repo.save(new Invoice(number));
        audit.record("Invoice", saved.getId(), "CREATED", "number=" + number);
        return saved;
    }
}
```

O `ModuleAuditRecorder` preenche automaticamente o nome do serviço, `tenantKey`, `tenantId`, `actorUsername`, `actorId` e timestamp.

### 6. Dados da plataforma (`sdk.platform`) e erros RFC 7807 (`sdk.web`)

- `PlatformClient.currentTenant()` → `TenantInfo(id, key, name, appName, paletteId)`
- `PlatformClient.currentUser()` → `UserProfile(id, username, name, email, locale, avatarFileId, root, permissions, groups, tenant)`
- Ambos encaminham o `Authorization: Bearer` da requisição ao `auth-service /me`, com cache por token (30s por padrão) e validação de que o tenant retornado corresponde ao token.
- `ApiProblem.notFound("Fatura")`, `ApiProblem.badRequest(...)`, `ApiProblem.conflict(...)`, `ApiProblem.forbidden(...)` são convertidos em `application/problem+json` pelo `ModuleProblemAdvice`.

### 7. Suporte completo a testes (`sdk.testing`)

O SDK inclui o pacote `net.bombonato.olympus.sdk.testing` (`spring-security-test` como dependência `<optional>true</optional>`, já presente via `spring-boot-starter-test` nos testes dos módulos):

- `OlympusTestTokens.user(username, tenantId, tenantKey, root, permissions...)` — cria um `RequestPostProcessor` de `MockMvc` com um `Jwt` autêntico do Olympus (já populando `OlympusPrincipal`, permissões e `tid`).
- `OlympusTestTokens.principal(username, tenantId, tenantKey, root, permissions...)` — constrói um `OlympusPrincipal` diretamente para testes unitários.
- `OlympusTestTokens.serviceToken(moduleKey, scope)` / `serviceJwt(moduleKey, scope)` — token de serviço do backup da plataforma (`svc=olympus-backup`, `aud` `[olympus, module:<key>]`, sem permissões) para testar os endpoints de export/import.
- `PrincipalClaims` — builder fluente de claims JWT (`sub`, `username`, `tenantId`, `tenantKey`, `root`, `permissions`, `locale`).
- `TenantTestSupport.runAsTenant(tenantId, () -> ...)` / `TenantTestSupport.callAsTenant(tenantId, () -> ...)` — executa código JPA/service em testes dentro de um tenant específico sem precisar passar pelo HTTP.

Exemplo de teste de isolamento entre tenants:

```java
@Test
void tenantBCannotReadTenantAData() throws Exception {
    UUID idA = createInvoice(OlympusTestTokens.user("ada", TENANT_A, "tenant-a", false, "BILLING_INVOICE_READ", "BILLING_INVOICE_WRITE"), "NF-001");

    // Nem mesmo rootuser logado no tenant B pode enxergar registros do tenant A:
    mvc.perform(get("/invoices/" + idA)
                    .with(OlympusTestTokens.user("rootuser", TENANT_B, "tenant-b", true)))
            .andExpect(status().isNotFound());
}
```

---

## Propriedades de configuração (`olympus.module.*`)

| Propriedade | Variável de ambiente típica | Padrão | Descrição |
| --- | --- | --- | --- |
| `olympus.module.jwks-uri` | `OLYMPUS_JWKS_URI` | `http://auth-service:8081/.well-known/jwks.json` | Endpoint JWKS do `auth-service` na rede `olympus-net` |
| `olympus.module.issuer` | `OLYMPUS_ISSUER` | `olympus` | Claim `iss` esperada no token |
| `olympus.module.audience` | `OLYMPUS_AUDIENCE` | `olympus` | Claim `aud` esperada no token |
| `olympus.module.platform-url` | `OLYMPUS_PLATFORM_URL` | `http://auth-service:8081` | URL interna do `auth-service` para o `PlatformClient` |
| `olympus.module.platform-cache-ttl` | — | `30s` | Tempo de cache por token das chamadas `/me` |
| `olympus.module.platform-timeout` | — | `3s` | Timeout de conexão/leitura do `PlatformClient` |
| `olympus.module.public-base-url` | `OLYMPUS_MODULE_BASE_URL` | `http://<spring.application.name>:<port>` | URL interna impressa no log de startup para cadastro na UI do Olympus |
