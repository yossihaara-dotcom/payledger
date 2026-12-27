# PayLedger

[![PayLedger CI](https://github.com/yossihaara-dotcom/payledger/actions/workflows/ci.yml/badge.svg)](https://github.com/yossihaara-dotcom/payledger/actions/workflows/ci.yml)
![Java 25](https://img.shields.io/badge/Java-25-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 4.1.1](https://img.shields.io/badge/Spring%20Boot-4.1.1-6DB33F?logo=springboot&logoColor=white)
![MySQL 8.4](https://img.shields.io/badge/MySQL-8.4%20%7C%20MariaDB%2010.4-4479A1?logo=mysql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Multi--Stage-2496ED?logo=docker&logoColor=white)

**Double-Entry Wallet Ledger, Idempotent Transfers & Resilient Webhook Engine** built with **Java 25**, **Spring Boot 4.1.1**, **Flyway**, **ArchUnit**, and **MariaDB 10.4 / MySQL 8.4**.

> Designed to prove production backend fundamentals — financial data integrity, concurrency safety, distributed-style reliability without heavy brokers, and measured SQL optimization on 120K+ rows.

---

## 1. Architecture (Modular Monolith + ArchUnit)

PayLedger uses a strict `package-by-feature` Modular Monolith enforced automatically on every test run via **ArchUnit**:

```mermaid
flowchart TD
    API["REST API (/api/v1/*) + OpenAPI 3.1"] --> ACC["account"]
    API --> LED["ledger (double-entry & reconcile)"]
    API --> TRF["transfer (deposit / transfer / refund)"]
    API --> OBX["outbox (relay & DLQ replay)"]
    API --> WH["webhook (HMAC inbound & outbound)"]
    TRF --> IDEM["idempotency"]
    TRF --> LED
    TRF --> OBX
    WH --> TRF
    WH -. "implements EventPublisher" .-> OBX
    LED --> ACC
    ACC --> SHD["shared (Money, ProblemDetail, MDC, Clock)"]
    LED --> SHD
    TRF --> SHD
    IDEM --> SHD
    OBX --> SHD
    WH --> SHD
```

**Automated ArchUnit Rules (`ArchitectureTests.java`):**
1. Zero cyclic dependencies between feature slices.
2. `@RestController` classes cannot depend on `*Repository`.
3. `*.internal..` packages are encapsulated within their owning module.
4. Zero `float`/`double` fields, parameters, or return types in `Money`, `ledger`, or `transfer`.

---

## 2. Engineering Highlights & Evidence

- **Immutable Double-Entry Ledger:** Every money movement writes balanced `journal_entries` + `journal_lines` (`SUM(DEBIT) == SUM(CREDIT)`, `BIGINT` minor units `VND`). Refunds create immutable *Reversal Entries* (`UNIQUE(reverses_entry_id)` prevents double refund).
- **Atomic Idempotency Claim:** Mandatory `Idempotency-Key` header claimed atomically via `PRIMARY KEY (idempotency_key, scope)` with 30-day retention, constant-time SHA-256 payload guard (`422 IDEMPOTENCY_KEY_REUSED`), in-flight rejection (`409`), and completion committed in the **same DB transaction** as the ledger write.
- **Deadlock-Free Concurrency:** Accounts are always locked in ascending ID order (`ORDER BY id ASC FOR UPDATE` via portable native SQL supporting both MariaDB `10.4` and MySQL `8.4` — bypassing Hibernate 7's `FOR UPDATE OF alias` syntax mismatch).
- **Transactional Outbox + Exponential Backoff + DLQ Replay:** Outbox events are persisted in the same transaction as ledger writes (`Propagation.MANDATORY`), dispatched via the swappable `EventPublisher` interface, retried with exponential backoff + `±20%` jitter, parked in `DEAD` (DLQ) after 5 failures, and replayable via API.
- **HMAC-SHA256 Webhooks:** Inbound webhooks verify signatures in constant time (`MessageDigest.isEqual`) and deduplicate via `UNIQUE(provider, provider_tx_id)` with rollback cleanup. Includes an internal mock merchant (`internal://mock-merchant`) for deterministic DLQ demos.
- **Observability & Error Standards:** RFC 7807 `ProblemDetail` (`application/problem+json`), `X-Request-Id` correlation filter in SLF4J MDC, Actuator `/actuator/health`, graceful shutdown, and UTC `DATETIME(6)` precision matching.

---

## 3. SQL Benchmark — 120,000 `journal_lines` (Real Measurement)

Reproducible via [`scripts/BenchmarkKeyset.java`](scripts/BenchmarkKeyset.java) on **MariaDB `10.4.32`** (`60,000` balanced entries, `60,000` rows on hot wallet `account_id = 2`, 15 warmed-up runs at page depth `50,000`, `LIMIT 20`):

| Query Strategy | `EXPLAIN type` | Index Used (`key_len`) | Estimated `rows` | `Extra` | Avg | p95 | Speedup |
| :--- | :--- | :--- | ---: | :--- | ---: | ---: | ---: |
| No-Index `OFFSET 50000` | `ALL` | `null` | `119,762` | `Using where; Using filesort` | `134.57 ms` | `243.93 ms` | `1.0x` |
| Composite Index `OFFSET 50000` | `ref` | `idx_journal_lines_account_cursor` (`8`) | `59,881` | `Using where` | `141.71 ms` | `259.65 ms` | `0.9x` |
| **Composite Index + Keyset Cursor** | **`range`** | **`idx_journal_lines_account_cursor` (`24`)** | **`18,173`*** | `Using where` | **`2.32 ms`** | **`4.08 ms`** | **`61.2x`** |

*\*Stops reading after 21 matching rows (`LIMIT 21`) instead of scanning and discarding 50,000 rows.*

**Takeaway:** Adding a composite index alone does **not** fix deep `OFFSET` pagination (`141.71 ms`). Switching to **Keyset Cursor Pagination** (`(created_at, id)`) utilizes all 24 bytes of the index key and cuts p95 latency from **`259.65 ms` → `4.08 ms`**.

---

## 4. Test & Verification Summary (`.\mvnw.cmd test` — 22/22 Pass)

| Test Suite | Verified Invariant | Result |
| :--- | :--- | :--- |
| `ArchitectureTests` (ArchUnit) | 0 cycles, no controller→repo, `*.internal` hidden, no `float`/`double` | **4/4 Pass** |
| `ConcurrencyStressTests` (real DB) | 20 threads `A ↔ B` (**0 deadlocks**), 20 threads same `Idempotency-Key` (**1 entry**), 30 threads racing 50k balance (**5 pass / 25 `409`, final balance `0`**) | **3/3 Pass** |
| `TransferAndIdempotencyIntegrationTests` | Replay, `422` payload mismatch, immutable reversal refund, `409` double-refund blocked | **2/2 Pass** |
| `OutboxWebhookAndReconcileIntegrationTests` | 5x backoff retries → `DEAD` (DLQ) → `replay()` → `PUBLISHED`; HMAC `401` / `ACCEPTED` / `DUPLICATE`; `reconcile()` `balanced=true` | **2/2 Pass** |
| `PayLedgerIntegrationTests` | Flyway `V1` + `ddl-auto=validate`, double-entry, Keyset Pagination 2 pages (0 overlap) | **1/1 Pass** |
| `MoneyTests`, `LedgerServiceUnitTests`, `HmacSignerUnitTests`, `BackoffPolicyUnitTests` | Pure unit invariants (VND-only, `422` unbalanced, HMAC constant-time, jitter bounds) | **10/10 Pass** |

---

## 5. Key API Endpoints (Swagger UI: `/swagger-ui.html`)

| Method & Path | Purpose |
| :--- | :--- |
| `POST /api/v1/accounts` / `GET /api/v1/accounts/{id}` | Create `USER_WALLET` & inspect balance |
| `GET /api/v1/accounts/{id}/entries?cursor=&limit=20` | Account statement (Keyset Cursor Pagination) |
| `POST /api/v1/deposits` | Idempotent deposit (`Idempotency-Key` required) |
| `POST /api/v1/transfers` | Idempotent wallet transfer + optional fee |
| `POST /api/v1/transfers/{entryId}/refund` | Immutable reversal entry refund |
| `POST /api/v1/webhooks/inbound/{provider}` | HMAC-SHA256 signed inbound webhook |
| `GET /api/v1/outbox/dead-letters` | Inspect DLQ (`DEAD`) events |
| `POST /api/v1/outbox/{eventId}/replay` | Replay DLQ event to `PENDING` |
| `GET /api/v1/ledger/reconcile` | Audit `SUM(DEBIT) == SUM(CREDIT)` & account balances |
| `POST /api/v1/mock/merchant/fail-mode?enabled=true\|false` | Simulate merchant `500` errors for DLQ demo |

---

## 6. Local Quickstart (Windows PowerShell)

1. Start MariaDB/MySQL on `127.0.0.1:3306` (default DB: `payledger_db`, auto-created via JDBC URL).
2. Run tests:
   ```powershell
   .\mvnw.cmd test
   ```
3. Run application & open Swagger UI at `http://localhost:8080/swagger-ui.html`:
   ```powershell
   .\mvnw.cmd spring-boot:run
   ```
4. Re-run the 120K-row SQL benchmark:
   ```powershell
   java -cp "$env:USERPROFILE\.m2\repository\com\mysql\mysql-connector-j\9.7.0\mysql-connector-j-9.7.0.jar" scripts\BenchmarkKeyset.java
   ```

---

## 7. Design Documentation & ADRs
- [SPEC.md](docs/SPEC.md) · [ERD.md](docs/ERD.md) · [openapi.yaml](docs/openapi.yaml)
- [ADR-001 — Double-Entry Ledger & `BIGINT` Minor Units](docs/adr/ADR-001-double-entry-ledger-and-minor-units.md)
- [ADR-002 — Atomic Idempotency Claim & Ordered Row Locking](docs/adr/ADR-002-idempotency-and-ordered-locking.md)
- [ADR-003 — Transactional Outbox & DB-Backed DLQ vs Kafka](docs/adr/ADR-003-transactional-outbox-and-dlq-vs-kafka.md)
