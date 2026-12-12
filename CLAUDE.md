# finance-backend — hướng dẫn cho AI agent

## 1. Repo này là gì

Modular monolith (Spring Modulith) phục vụ app Finance mobile.
**Java 21 · Spring Boot 4.1.1 · Spring Modulith 2.1.1 · PostgreSQL · Redis · RabbitMQ · Gradle (Kotlin DSL).**

- Group: `com.uit.finance` · version `0.1.0-SNAPSHOT`
- Kiến trúc đã **chốt** ở `../ARCHITECTURE.md` (repo-level, tiếng Việt). Không tự đổi.
- Hợp đồng API `api/openapi.yaml` là nguồn sự thật duy nhất; `finance-mobile` pin bản này.
- Module hiện có: `identity` (user local + JIT provisioning từ Keycloak; xoá tài khoản 2 pha + Keycloak Admin API — ADR-008), `notification` (reference consumer), `ledger` (ví, danh mục, giao dịch — ADR-005), `budget` (ngân sách theo danh mục, ghi qua sync — ADR-007), `sync` (`/sync/push`, `/sync/pull`, `sync_ops`, `change_seq` — ADR-002; dọn tombstone 92 ngày (tối thiểu, ADR-009) + `410 sync.cursor_expired` — ADR-008; op `CREATE` chỉ ghi khi id chưa có — ADR-009 §3), `recurring` (khoản định kỳ: timeline phiên bản + ghi có điều kiện theo `revision` — ADR-009), `assistant` (tách câu nói thành giao dịch nháp bằng Gemini, không lưu gì, `503 assistant.unavailable` khi AI lỗi — ADR-010). Rate limit + giới hạn body ở `shared.web.limit`, cấu hình `app.request-limits`.
- Ngoài repo này chỉ còn `finance-mobile` (Kotlin Multiplatform) — **repo riêng, không sửa từ đây**.

## 2. Commands

Mọi lệnh thường dùng đều là target trong `Makefile`. Gõ `make` để xem danh sách đầy đủ.

| Lệnh | Chạy gì |
|---|---|
| `make` | Liệt kê mọi target (mặc định = `make help`) |
| `make up` | Postgres 17 + Redis 7 + RabbitMQ 4 + Keycloak 26 + Mailpit, chờ tới khi healthy — bắt buộc trước `make run` / `make itest` |
| `make run` | App ở `http://localhost:18473` |
| `make health` | Gọi `/actuator/health` xem app sống chưa |
| `make down` | Tắt hạ tầng, giữ dữ liệu |
| `make reset` | Tắt hạ tầng và xoá sạch volume — DB về trắng. **Hỏi user trước** |
| `make test` | Unit + **architecture tests** (ArchUnit + Modulith verify). Không cần Docker |
| `make itest` | Spring context + Testcontainers. **Cần Docker** |
| `make build` | Tất cả ở trên + `spotlessCheck` + boot jar |
| `make fmt` | Format google-java-format (chạy trước khi commit) |
| `make lint` | Chỉ kiểm tra format, không sửa file (giống CI) |
| `make api` | Sinh lại server interface từ `api/openapi.yaml` (tự chạy trước `compileJava`) |
| `make kc` | Mở Keycloak Admin Console — `admin` / `admin` (ADR-004) |
| `make mail` | Mở Mailpit đọc mail verify / reset password |
| `make kc-db` | Tạo database `keycloak` khi volume Postgres đã có sẵn từ trước |
| `make tunnel` | HTTPS công khai `*.trycloudflare.com` cho Keycloak + API — container `edge` (Caddy, chia path, chặn `/admin`) + `tunnel` (cloudflared). Không pull được image thì `TUNNEL_MODE=native make tunnel` (brew). URL **đổi mỗi lần bật lại**; ghi vào `deploy/.env`, `make run` tự lấy issuer mới |
| `make prod-secrets` / `prod-up` / `prod-backup` … | **Chạy trên server production**: stack `deploy/docker-compose.prod.yml` (profile Spring `prod`, Caddy + Let's Encrypt, SMTP Brevo). Hướng dẫn `deploy/PROD.md` |
| `make tunnel-off` / `make tunnel-url` | Tắt tunnel (quay về `http://10.0.2.2:8081`) / in URL đang dùng |

Chạy nối tiếp nhiều việc: `make up run`, `make fmt test itest`.

Không có lint riêng: **Spotless (google-java-format) là lint**; ArchUnit là "lint kiến trúc".
CI (`.github/workflows/ci.yml`) chạy: `spotlessCheck test` → `integrationTest` → `bootJar` (+ e2e theme Keycloak). Tag `v*` → build image ARM64 lên GHCR → `deploy.yml` SSH vào server chạy `deploy/release.sh <tag>` (tự rollback) + release `api/openapi.yaml`. Plan: `docs/CICD-PLAN.md` ở repo cha.

## 3. Architecture map

```
api/openapi.yaml                      hợp đồng — sửa Ở ĐÂY TRƯỚC, mọi thứ khác theo sau
src/main/java/com/uit/finance
├─ FinanceApplication                 @Modulithic entry point + Clock bean
├─ shared/                            nền tảng dùng chung (KHÔNG phải module nghiệp vụ)
│  ├─ kernel/                         Money, UserId, DomainEvent, AggregateRoot, DomainException,
│  │                                  ErrorCategory, Ensure — Java thuần, zero framework
│  ├─ web/                            RFC 7807 problem, cursor paging, idempotency/ (Redis filter)
│  ├─ persistence/                    AbstractJpaEntity (id, version, audit, soft delete)
│  ├─ security/                       resource server thuần (verify JWT Keycloak), CurrentUserResolver SPI,
│                                    AudienceValidator, AuthenticatedUser (trả users.id nội bộ)
│  └─ messaging/                      FinanceExchanges, ConsumerQueues, EventEnvelope,
│                                     EventExternalizationConfig, EventDeduplicator, InboundEvents
└─ modules/<name>/                    domain → application → adapter (xem .claude/rules/architecture-boundaries.md)
src/main/resources/db/migration       Flyway V1 (outbox+dedup), V2 (identity), V3 (external IdP), V4 (ledger), V5 (sync user_sync_state), V6 (sync_ops), V7 (budget), V8 (xoá tài khoản), V9 (mốc dọn tombstone), V10 (index tombstone ledger), V11 (index tombstone budget), V12 (recurring), V13 (khoá chính phiên bản recurring)
src/test/…/architecture               ArchitectureRulesTest (luật 1–8 + #10), ModularityTest
src/integrationTest                   Testcontainers end-to-end
docs/adr/ADR-001..010                 quyết định (004 = Keycloak, 005 = ledger, 006 = bảo mật dữ liệu, 007 = budget, 008 = vòng đời tài khoản, 009 = recurring, 010 = assistant; 002 = sync) · docs/module-template.md
```

Luồng một event: `@Transactional use case` → `DomainEventPublisher.publishAll` → outbox (`event_publication`, cùng transaction) → sau commit externalize sang exchange `finance.events` → consumer queue → `EventDeduplicator.executeOnce`.

## 4. Rule bắt buộc (luôn áp dụng)

Đọc đầy đủ trong `.claude/rules/`:

| File | Nội dung |
|---|---|
| `architecture-boundaries.md` | 8 luật Clean Architecture + ranh giới module Modulith |
| `contract-first-api.md` | `api/openapi.yaml` trước, controller implement interface sinh ra |
| `coding-standards.md` | Java 21 idiom, record, mapper viết tay, visibility, Spotless |
| `testing-policy.md` | test nào ở đâu, fake port, Testcontainers |
| `data-and-migration-safety.md` | Flyway, `ddl-auto=validate`, cột chuẩn, soft delete |
| `messaging-contracts.md` | routing key, envelope, outbox, dedup, DLX |

Tóm tắt không được vi phạm:
1. `domain` + `shared.kernel` **không** import Spring / JPA / Jackson / Jakarta.
2. JPA entity ≠ domain model; mapper hai chiều **viết tay**.
3. `@Transactional` **chỉ** ở `application/service`.
4. Module nói chuyện qua `port/in` public hoặc domain event — **cấm đụng bảng của nhau**.
5. Mọi POST/PUT/PATCH dưới `/api/` bắt buộc header `Idempotency-Key` (UUID).
6. Migration là file Flyway mới, **không sửa file đã merge**.

## 5. Dùng skill nào khi nào

| Task | Skill |
|---|---|
| Thêm/sửa endpoint HTTP | `.claude/skills/add-api-endpoint/SKILL.md` |
| Tạo module nghiệp vụ mới | `.claude/skills/add-module/SKILL.md` |
| Đổi schema DB | `.claude/skills/write-migration/SKILL.md` |
| Consume domain event từ RabbitMQ | `.claude/skills/add-event-consumer/SKILL.md` |
| Debug 401/403, refresh token, idempotency | `.claude/skills/debug-auth-and-idempotency/SKILL.md` |
| Chạy app/hạ tầng local, verify trước khi bàn giao | `.claude/skills/run-local-stack/SKILL.md` |

## 6. Ghi chú về công cụ

- MCP `code-review-graph`: repo này có cache `.code-review-graph/graph.db`, nhưng `list_repos_tool` trả **0 registered repo** (kiểm tra 2026-09-18). Muốn dùng graph phải chạy `build_or_update_graph_tool` trước; nếu không, fallback Grep/Glob/Read là hợp lệ. **verify before use.**
- `bin/`, `build/`, `.gradle/` là output — đã gitignore, đừng đọc/sửa.
- JDK: toolchain khai báo Java 21 và tự provision qua foojay resolver. Máy dev hiện tại dùng JBR 25 làm `JAVA_HOME` (Gradle vẫn tự lấy 21 cho compile) — nếu build lỗi toolchain, **verify before use**.
