# PayLedger — Đặc tả Kỹ thuật (Spec)

- **Phiên bản:** 1.0 (Draft chờ duyệt trước khi code)
- **Ngày:** 2026-12-27
- **Định hướng:** Dự án B trong Lộ trình 20 tuần — chứng minh kỹ năng **toàn vẹn dữ liệu tài chính, concurrency, idempotency, xử lý lỗi phân tán & tối ưu SQL 100K+ bản ghi**.
- **Ràng buộc môi trường:** Chạy mượt trên **Windows Core i3 / RAM thấp / 0 Docker local** (dùng XAMPP MariaDB `10.4.32` local; GitHub Actions chạy `mysql:8.4` + full test + multi-stage `Dockerfile` trên cloud).

---

## 1. Mục tiêu & Phạm vi

### Trong phạm vi (MVP)
1. **Quản lý tài khoản sổ cái (`account`):** Mở ví người dùng (`USER_WALLET`), tạo sẵn các tài khoản hệ thống (`SYSTEM_CLEARING`, `SYSTEM_FEES`, `EXTERNAL_SETTLEMENT`), xem số dư và khóa/mở ví.
2. **Sổ cái kép bất biến (`ledger`):** Mọi biến động tiền đi qua `journal_entries` + `journal_lines` (`DEBIT`/`CREDIT`, `amount_minor > 0`), bất biến (append-only, muốn hoàn tiền phải tạo **bút toán đảo chiều** — *Reversal Entry*).
3. **Giao dịch chuyển tiền / nạp / rút / hoàn (`transfer`):**
   - Nạp tiền (`DEPOSIT`: `EXTERNAL_SETTLEMENT → USER_WALLET`)
   - Chuyển khoản nội bộ (`TRANSFER`: `USER_A → USER_B`, có thể kèm phí `→ SYSTEM_FEES`)
   - Hoàn tiền / đảo bút toán (`REFUND`: `USER_B → USER_A`)
   - Bắt buộc header **`Idempotency-Key`** cho mọi endpoint ghi tiền.
4. **Sao kê lịch sử (`ledger` query):** **Keyset / Cursor Pagination** (`cursor = createdAt|id`) trên bảng lớn **100,000+ `journal_lines`**, có bảng đo `EXPLAIN ANALYZE` trước/sau index.
5. **Inbound Payment Webhook (`webhook`):** Nhận webhook thanh toán giả lập bên thứ 3, xác thực **HMAC-SHA256** (`MessageDigest.isEqual`), chống trùng bằng `UNIQUE(provider, provider_tx_id)`.
6. **Transactional Outbox & Outbound Webhook Delivery (`outbox` + `webhook`):**
   - Ghi event vào `outbox_events` trong **cùng 1 DB transaction** với bút toán sổ cái.
   - Worker chạy nền (Spring `@Scheduled` hoặc `ExecutorService`) gửi webhook tới merchant với **Exponential Backoff + Jitter**, **Circuit Breaker / Timeout**, quá `max_attempts` đẩy sang trạng thái **`DEAD` (DLQ)** + API xem/replay thủ công.
7. **Reconciliation Job (Đối soát tự động):** API/job kiểm tra bất biến **`SUM(DEBIT) == SUM(CREDIT)`** cho toàn sổ cái và đối chiếu `ledger_accounts.balance_minor` với tổng từ `journal_lines`.

### Ngoài phạm vi (giữ dự án gọn, sâu)
- Không làm Frontend thương mại điện tử cầu kỳ (dùng Swagger UI + 1 trang HTML/stat tối giản nếu cần).
- Không dùng Kafka / Redis bắt buộc / Microservices (mô phỏng chuẩn bằng MariaDB + interface tách sẵn — xem `ADR-003`).
- Không xử lý đa tiền tệ quy đổi FX phức tạp (chốt `VND` minor unit `BIGINT` — vẫn giữ cột `currency CHAR(3)` sẵn đường mở rộng).

---

## 2. Yêu cầu Phi chức năng (NFR)

| Hạng mục | Mục tiêu cụ thể (để đo và đưa lên CV) |
| :--- | :--- |
| **Toàn vẹn dữ liệu** | **0** sai lệch số dư, **0** âm ví, **0** deadlock, **0** double-charge dưới tải 20–50 request đồng thời |
| **Idempotency** | Giữ khóa **≥ 30 ngày** (dài hơn chu kỳ replay DLQ 7 ngày); trùng key + khác body → `422 IDEMPOTENCY_KEY_REUSED`; trùng key đang chạy → `409 Conflict` |
| **Hiệu năng truy vấn** | Truy vấn sao kê 20 dòng trên **100,000+ `journal_lines`** dùng Composite Index + Keyset Cursor: mục tiêu **p95 < 50ms** trên local MariaDB |
| **Bảo mật** | HMAC-SHA256 constant-time (`MessageDigest.isEqual`), không lộ secret trong Git/log, `X-Request-Id` qua SLF4J MDC, lỗi API thống nhất **RFC 7807 `ProblemDetail`** |
| **Kiến trúc** | Modular Monolith (`package-by-feature`) kiểm chứng tự động bằng **ArchUnit** trong CI |
| **Vận hành** | Flyway migration (`V1__`, `V2__`), Hibernate `ddl-auto=validate`, `open-in-view=false`, Actuator `/actuator/health`, Graceful Shutdown, GitHub Actions CI + `mysql:8.4` |

---

## 3. Kiến trúc Modular Monolith (`package-by-feature`)

```mermaid
flowchart TD
    API["REST Controllers (/api/v1/*) + OpenAPI"] --> IDEM["idempotency"]
    API --> ACC["account"]
    API --> TRF["transfer"]
    API --> WH["webhook (inbound & outbound)"]
    API --> OBX["outbox (relay & DLQ replay)"]
    TRF --> LED["ledger (double-entry engine)"]
    TRF --> OBX
    WH --> TRF
    OBX --> WH
    LED --> ACC
    ACC --> SHD["shared (Money, ProblemDetail, MDC, Clock)"]
    LED --> SHD
    TRF --> SHD
    IDEM --> SHD
    WH --> SHD
    OBX --> SHD
```

### Quy tắc ArchUnit bắt buộc (chạy tự động cùng `mvn test`)
1. Không module nào được phụ thuộc vòng tròn (*no cycles between slices*).
2. Controller chỉ được gọi **public Facade / Service** — cấm inject trực tiếp `*Repository` từ controller.
3. Package `*.internal` (Entity, Repository, Helper nội bộ) của module A **cấm** bị module B truy cập trực tiếp.
4. Không sử dụng `double` / `float` cho bất kỳ biến tiền tệ nào trong `ledger` hoặc `transfer`.

---

## 4. Luồng Chuyển tiền Idempotent & Chống Deadlock

```mermaid
sequenceDiagram
  participant C as Client
  participant I as Idempotency Guard
  participant T as Transfer Service
  participant DB as MariaDB / MySQL
  participant W as Outbox Worker
  participant M as Merchant Webhook

  C->>I: POST /api/v1/transfers (Idempotency-Key)
  I->>DB: INSERT idempotency_keys (UNIQUE, state=IN_PROGRESS, request_hash)
  alt Key da ton tai
    DB-->>I: Duplicate Key Error
    I-->>C: 200/201 replay (if COMPLETED & hash match) / 422 (hash mismatch) / 409 (IN_PROGRESS)
  else Key moi (claim thanh cong)
    T->>DB: BEGIN TX -> SELECT ledger_accounts ORDER BY id ASC FOR UPDATE
    T->>DB: Check balance >= amount + fee -> INSERT journal_entries + journal_lines
    T->>DB: UPDATE balance_minor + INSERT outbox_events (PENDING)
    T->>DB: UPDATE idempotency_keys (COMPLETED, response_json) -> COMMIT
    T-->>C: 201 Created (transfer result)
  end
  loop Moi 5s (async)
    W->>DB: Claim PENDING outbox_events (next_attempt_at <= now)
    W->>M: POST webhook (X-PayLedger-Signature: HMAC-SHA256)
    alt 2xx OK
      W->>DB: Mark PUBLISHED + log webhook_deliveries
    else Timeout / 5xx / Error
      W->>DB: Exponential Backoff + Jitter (or DEAD after max_attempts)
    end
  end
```

---

## 5. Danh sách API chính (chi tiết xem [openapi.yaml](openapi.yaml))

| Method & Path | Mô tả | Bảo vệ / Ghi chú |
| :--- | :--- | :--- |
| `POST /api/v1/accounts` | Mở ví mới cho người dùng | Validate bean, `201 Created` |
| `GET /api/v1/accounts/{accountId}` | Xem thông tin & số dư ví | `404` nếu không tồn tại |
| `GET /api/v1/accounts/{accountId}/entries` | Sao kê lịch sử giao dịch | **Keyset Pagination** (`cursor`, `limit`) |
| `POST /api/v1/deposits` | Nạp tiền vào ví | Bắt buộc **`Idempotency-Key`** |
| `POST /api/v1/transfers` | Chuyển tiền nội bộ (+ phí tùy chọn) | Bắt buộc **`Idempotency-Key`**, Ordered Locking |
| `POST /api/v1/transfers/{entryId}/refund` | Hoàn tiền bằng bút toán đảo chiều | Bắt buộc **`Idempotency-Key`**, chỉ refund tối đa 1 lần |
| `POST /api/v1/webhooks/inbound/{provider}` | Nhận callback thanh toán giả lập | Xác thực **`X-Signature` (HMAC-SHA256)** + unique `provider_tx_id` |
| `GET /api/v1/outbox/dead-letters` | Xem danh sách event lỗi (`DEAD`) | Phân trang cursor |
| `POST /api/v1/outbox/{eventId}/replay` | Đẩy lại event từ DLQ sang `PENDING` | An toàn nhờ idempotent consumer |
| `GET /api/v1/ledger/reconcile` | Chạy kiểm toán cân bằng sổ cái | Trả `balanced: true/false` + danh sách lệch (nếu có) |

---

## 6. Tech Stack (Tối ưu cho máy Core i3)
- **Java 25**, **Spring Boot 4.1.1** (`webmvc`, `data-jpa`, `validation`, `actuator`, `spring-boot-starter-flyway`, `flyway-mysql`)
- **OpenAPI:** `springdoc-openapi-starter-webmvc-ui`
- **Database:** XAMPP MariaDB `10.4.32` local / MySQL `8.4` trên GitHub Actions CI
- **Testing:** JUnit 5, Mockito, AssertJ, **ArchUnit**, Stress tests bằng `ExecutorService` + `CountDownLatch`
- **Build & CI:** Maven Wrapper (`mvnw.cmd`), GitHub Actions (`mysql:8.4` + full test + Docker build check), multi-stage `Dockerfile`

---

## 7. Ma trận Kiểm thử bắt buộc (Definition of Done)
1. **Unit tests:** Bất biến `SUM(DEBIT) == SUM(CREDIT)`, từ chối số âm / `0` / chuyển cho chính mình, HMAC verify constant-time, Backoff + Jitter calculation, Reversal Entry.
2. **Concurrency Stress Tests (DB thật / MariaDB):**
   - 20 luồng chuyển ngược chiều `A ↔ B` cùng lúc → **0 deadlock**, tổng `A + B` không đổi.
   - 20 luồng cùng gửi **1 `Idempotency-Key`** → **đúng 1 bút toán** được ghi, các luồng còn lại nhận replay / `409`.
   - 30 luồng cùng rút tiền từ ví chỉ đủ 5 lần → **đúng 5 thành công, 25 `409 INSUFFICIENT_FUNDS`**, số dư không bao giờ âm.
3. **Architecture Test (`ArchUnit`):** 0 cycle, controller không đụng repository, giữ kín `*.internal`.
4. **Benchmark SQL 100K+ rows:** Script seed `100,000+` `journal_lines`, lưu kết quả `EXPLAIN ANALYZE` + thời gian Offset vs Keyset ngay trong `README.md`.

---

## 8. Kế hoạch triển khai 4 Sprint nhỏ (tương ứng Tuần 5–10)
- **Sprint 1:** Khởi tạo skeleton Spring Boot 4.1.1 + Flyway `V1` + `shared` (`ProblemDetail`, `MDC`, `Clock`) + `ArchUnit` + `account` & `ledger` core.
- **Sprint 2:** `idempotency` atomic claim + `transfer` (Deposit / Transfer / Refund) + Concurrency Stress Tests.
- **Sprint 3:** `outbox` relay worker (Backoff + Jitter + DLQ Replay) + `webhook` inbound/outbound (HMAC-SHA256) + Reconciliation API.
- **Sprint 4:** Seed 100K+ dòng + đo `EXPLAIN` + GitHub Actions CI (`mysql:8.4`) + `Dockerfile` + `README.md` chuẩn tuyển dụng.
