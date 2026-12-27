# CLAUDE.md

## Project

Ampairs — business management SaaS. Backend (Spring Boot 4.1 + Kotlin 2.4 + Java 21), Web (Angular 20 + M3, separate repo), Mobile (Compose Multiplatform, separate repo).

- 25 domain modules at root + `ampairs_service` aggregator (core, notification, auth, user, workspace, form, event, file, product, business, customer, supplier, order, invoice, purchase, payment, pricing, tax, unit, setting, printing, agent, sequence, subscription, ecom)
- Package convention: `com.ampairs.{module}.{domain|repository|service|controller}`
- Each module has its own `CLAUDE.md` — read it when working in that directory
- Full module docs: `docs/modules/`

## Non-negotiable rules (apply everywhere)

### 1. Timestamps — always `Instant`, never `LocalDateTime`
```kotlin
var createdAt: Instant = Instant.now()  // ✅
```
DB: `TIMESTAMP` (MySQL) / `TIMESTAMPTZ` (Postgres). JDBC URL: `?serverTimezone=UTC`.

### 2. DTO isolation — never expose JPA entities in API responses
```kotlin
fun Product.asProductResponse(): ProductResponse = ProductResponse(uid, name, ...)
```
Request/Response DTOs in `domain/dto/`. Validation with `@field:NotBlank`, `@Valid`.

### 3. JSON — global `SNAKE_CASE`, no `@JsonProperty` for standard fields
```kotlin
var countryCode: Int = 91   // → "country_code" automatically
```

### 4. API responses — always `ApiResponse<T>` wrapper
```kotlin
return ApiResponse.success(data)  // exceptions bubble to GlobalExceptionHandler
```

### 5. No try/catch in controllers for business exceptions
Let them bubble. Controllers handle HTTP only.

### 6. Tenant context — set at controller level, never in services
```kotlin
TenantContextHolder.setCurrentTenant(workspaceId)
try { ... } finally { TenantContextHolder.clear() }
```
Every workspace-scoped request requires `X-Workspace-ID` header.

### 7. `@EntityGraph` for relationships — prevent N+1
Define `@NamedEntityGraph` on entity. Use `@EntityGraph("Entity.graph")` on repo method.

### 8. Spring Data derived queries over `@Query`
Use `@Query` only when method name cannot express intent.

### 9. Offline-sync endpoints — one canonical `/sync` contract
Every syncable resource exposes `GET` + `POST /{module}/v1/{resource}/sync` (snake_case params,
pull feed includes soft-deleted rows, in-band delete, UID-keyed bulk upsert). Full spec +
controller/service skeleton + checklist: `docs/guides/offline-sync-contract.md`. Off-contract by
design: `tax` (subscribe model), `file` (multipart).

## Feature development workflow (speckit)
```
/speckit.specify → /speckit.clarify → /speckit.plan → /speckit.tasks → /speckit.analyze → /speckit.implement
```
Specs in `specs/{###-feature}/`. Next number: `032` (check `ls specs/` — highest existing is `031`).

### Enforced by tests
Rules 1, 2, 4, 6, 9 and the module boundaries are checked by `ArchitectureRulesTest`. After changing
backend code run `./gradlew :ampairs_service:test` (about 30 seconds). If it fails, fix the code, not
the lists: `docs/guides/architecture-rules.md`.

The same command checks the recorded JSON of every `/sync` endpoint, which installed apps depend on:
`docs/guides/sync-contract-test.md`.

`./gradlew :ampairs_service:e2eTest` (about a minute, needs Docker) runs order → invoice → payment → sync
against the real application. Run it after changing any of those. Never edit an existing scenario to make
it pass: `docs/guides/end-to-end-scenarios.md`.

### Agent-built issues
Issues labelled `agent:build` are built and reviewed by cloud agents: `docs/guides/software-factory.md`.

## Build commands
```bash
./gradlew buildAll          # build all
./gradlew testAll           # test all (needs Docker)
./gradlew ciBuild           # CI gate
./gradlew :ampairs_service:bootRun
./gradlew :ampairs_service:flywayInfo
```

## Flyway migrations
- Paths (write BOTH — dev/runtime DB is **PostgreSQL**; MySQL kept for parity):
  - `{module}/src/main/resources/db/migration/postgresql/`
  - `{module}/src/main/resources/db/migration/mysql/`
- Versions are **global across all modules** — pick a number unused by any module (`:ampairs_service:flywayInfo`).
- Naming: `V{semver}__description.sql`
- Never modify applied migrations — write a new version

## Related repos
- Web: https://github.com/omprakashsrv/ampairs-web
- Mobile: https://github.com/omprakashsrv/ampairs-app
