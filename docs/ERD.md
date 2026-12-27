# PayLedger — Sơ đồ Thực thể (ERD) & Thiết kế Cơ sở Dữ liệu

## 1. Sơ đồ ERD (Mermaid)

```mermaid
erDiagram
    LEDGER_ACCOUNTS ||--o{ JOURNAL_LINES : records
    JOURNAL_ENTRIES ||--|{ JOURNAL_LINES : contains
    JOURNAL_ENTRIES ||--o| JOURNAL_ENTRIES : reverses
    OUTBOX_EVENTS ||--o{ WEBHOOK_DELIVERIES : triggers
    WEBHOOK_ENDPOINTS ||--o{ WEBHOOK_DELIVERIES : receives

    LEDGER_ACCOUNTS {
        bigint id PK
        varchar code UK
        varchar owner_id
        varchar account_type
        char currency
        varchar status
        bigint balance_minor
        bigint version
        datetime created_at
    }
    JOURNAL_ENTRIES {
        bigint id PK
        varchar reference_code UK
        varchar entry_type
        varchar status
        bigint reverses_entry_id FK
        varchar description
        datetime created_at
    }
    JOURNAL_LINES {
        bigint id PK
        bigint entry_id FK
        bigint account_id FK
        varchar direction
        bigint amount_minor
        datetime created_at
    }
    IDEMPOTENCY_KEYS {
        varchar idempotency_key PK
        varchar scope
        char request_hash
        varchar state
        int response_status
        text response_body_json
        datetime expires_at
        datetime created_at
    }
    OUTBOX_EVENTS {
        bigint id PK
        varchar event_id UK
        varchar aggregate_type
        varchar aggregate_id
        varchar event_type
        text payload_json
        varchar status
        int attempt_count
        int max_attempts
        datetime next_attempt_at
        varchar last_error
        datetime created_at
        datetime updated_at
    }
    INBOUND_WEBHOOKS {
        bigint id PK
        varchar provider
        varchar provider_tx_id
        char payload_hash
        tinyint signature_valid
        varchar status
        datetime received_at
    }
    WEBHOOK_ENDPOINTS {
        bigint id PK
        varchar merchant_id
        varchar target_url
        varchar signing_secret
        tinyint active
        datetime created_at
    }
    WEBHOOK_DELIVERIES {
        bigint id PK
        varchar event_id FK
        bigint endpoint_id FK
        int attempt_number
        int http_status
        varchar response_snippet
        int duration_ms
        datetime delivered_at
    }
```

---

## 2. Thiết kế Bảng Chi tiết (`V1__init_payledger.sql`)

```sql
-- 1. Tài khoản sổ cái (ví user + tài khoản hệ thống)
CREATE TABLE ledger_accounts (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    code          VARCHAR(64)  NOT NULL,
    owner_id      VARCHAR(64)  NULL,
    account_type  VARCHAR(30)  NOT NULL, -- USER_WALLET | SYSTEM_CLEARING | SYSTEM_FEES | EXTERNAL_SETTLEMENT
    currency      CHAR(3)      NOT NULL DEFAULT 'VND',
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | FROZEN | CLOSED
    balance_minor BIGINT       NOT NULL DEFAULT 0,
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_ledger_accounts_code (code),
    KEY idx_ledger_accounts_owner (owner_id, account_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. Tiêu đề bút toán (bất biến - append only)
CREATE TABLE journal_entries (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    reference_code    VARCHAR(64)  NOT NULL,
    entry_type        VARCHAR(30)  NOT NULL, -- DEPOSIT | TRANSFER | REFUND | ADJUSTMENT
    status            VARCHAR(20)  NOT NULL DEFAULT 'POSTED', -- POSTED
    reverses_entry_id BIGINT       NULL,
    description       VARCHAR(300) NULL,
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_journal_entries_ref (reference_code),
    UNIQUE KEY uq_journal_entries_reverses (reverses_entry_id),
    CONSTRAINT fk_journal_entries_reverses FOREIGN KEY (reverses_entry_id) REFERENCES journal_entries (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. Dòng Nợ / Có chi tiết (bất biến - bảng lớn 100K+ dòng)
CREATE TABLE journal_lines (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    entry_id     BIGINT      NOT NULL,
    account_id   BIGINT      NOT NULL,
    direction    VARCHAR(10) NOT NULL, -- DEBIT | CREDIT
    amount_minor BIGINT      NOT NULL,
    created_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT chk_journal_lines_amount CHECK (amount_minor > 0),
    CONSTRAINT chk_journal_lines_dir CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT fk_journal_lines_entry FOREIGN KEY (entry_id) REFERENCES journal_entries (id),
    CONSTRAINT fk_journal_lines_account FOREIGN KEY (account_id) REFERENCES ledger_accounts (id),
    KEY idx_journal_lines_entry (entry_id),
    -- Composite index chuẩn cho Keyset/Cursor Pagination sao kê theo tài khoản
    KEY idx_journal_lines_account_cursor (account_id, created_at DESC, id DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. Bảng Idempotency Keys (atomic claim qua PRIMARY KEY, giữ TTL >= 30 ngày)
CREATE TABLE idempotency_keys (
    idempotency_key    VARCHAR(128) NOT NULL,
    scope              VARCHAR(64)  NOT NULL, -- vd: POST:/api/v1/transfers
    request_hash       CHAR(64)     NOT NULL, -- SHA-256 của canonical body
    state              VARCHAR(20)  NOT NULL, -- IN_PROGRESS | COMPLETED | FAILED
    response_status    INT          NULL,
    response_body_json TEXT         NULL,
    expires_at         DATETIME(6)  NOT NULL,
    created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (idempotency_key, scope),
    KEY idx_idempotency_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. Transactional Outbox (chống dual-write) + DLQ (status = 'DEAD')
CREATE TABLE outbox_events (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    event_id        VARCHAR(64)   NOT NULL,
    aggregate_type  VARCHAR(40)   NOT NULL,
    aggregate_id    VARCHAR(64)   NOT NULL,
    event_type      VARCHAR(60)   NOT NULL,
    payload_json    TEXT          NOT NULL,
    status          VARCHAR(20)   NOT NULL DEFAULT 'PENDING', -- PENDING | PROCESSING | PUBLISHED | DEAD
    attempt_count   INT           NOT NULL DEFAULT 0,
    max_attempts    INT           NOT NULL DEFAULT 5,
    next_attempt_at DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    last_error      VARCHAR(500)  NULL,
    created_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_outbox_event_id (event_id),
    KEY idx_outbox_poll (status, next_attempt_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. Webhook đến (chống xử lý trùng theo provider + tx_id)
CREATE TABLE inbound_webhooks (
    id              BIGINT      NOT NULL AUTO_INCREMENT,
    provider        VARCHAR(40) NOT NULL,
    provider_tx_id  VARCHAR(128) NOT NULL,
    payload_hash    CHAR(64)    NOT NULL,
    signature_valid TINYINT(1)  NOT NULL,
    status          VARCHAR(20) NOT NULL, -- ACCEPTED | DUPLICATE | REJECTED
    received_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_inbound_webhook_tx (provider, provider_tx_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. Đăng ký Webhook đầu ra & Lịch sử giao hàng
CREATE TABLE webhook_endpoints (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    merchant_id    VARCHAR(64)  NOT NULL,
    target_url     VARCHAR(500) NOT NULL,
    signing_secret VARCHAR(128) NOT NULL,
    active         TINYINT(1)   NOT NULL DEFAULT 1,
    created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_webhook_endpoints_merchant (merchant_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE webhook_deliveries (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    event_id         VARCHAR(64)  NOT NULL,
    endpoint_id      BIGINT       NOT NULL,
    attempt_number   INT          NOT NULL,
    http_status      INT          NULL,
    response_snippet VARCHAR(500) NULL,
    duration_ms      INT          NOT NULL,
    delivered_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_webhook_deliveries_event (event_id),
    CONSTRAINT fk_webhook_deliveries_event FOREIGN KEY (event_id) REFERENCES outbox_events (event_id),
    CONSTRAINT fk_webhook_deliveries_endpoint FOREIGN KEY (endpoint_id) REFERENCES webhook_endpoints (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

---

## 3. Các Bất biến (Invariants) & Truy vấn Trọng tâm

### Bất biến 1 — Cân bằng Nợ/Có cho mọi bút toán
```sql
-- Phải luôn trả về 0 dòng!
SELECT entry_id,
       SUM(CASE WHEN direction = 'DEBIT'  THEN amount_minor ELSE 0 END) AS total_debit,
       SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE 0 END) AS total_credit
FROM journal_lines
GROUP BY entry_id
HAVING total_debit <> total_credit;
```

### Bất biến 2 — Đối chiếu số dư cached với tổng từ `journal_lines`
Quy ước với tài khoản **`USER_WALLET`** (tài khoản nguồn phải trả — Liability perspective):
- `CREDIT` **tăng** số dư ví người dùng, `DEBIT` **giảm** số dư ví người dùng.
- `balance_minor = SUM(CREDIT) - SUM(DEBIT)`.
- *(Với `EXTERNAL_SETTLEMENT`, cho phép số dư âm vì đó là nguồn tiền đi vào hệ thống.)*

### Truy vấn Trọng tâm — Keyset Pagination cho Sao kê 100K+ dòng
Sử dụng đúng composite index **`idx_journal_lines_account_cursor (account_id, created_at DESC, id DESC)`**:

```sql
SELECT id, entry_id, direction, amount_minor, created_at
FROM journal_lines
WHERE account_id = :accountId
  AND (
      created_at < :cursorCreatedAt
      OR (created_at = :cursorCreatedAt AND id < :cursorId)
  )
ORDER BY created_at DESC, id DESC
LIMIT :limitPlusOne; -- lấy thêm 1 dòng để biết còn hasNext hay không
```
*(Độ phức tạp ổn định $O(\log n + \text{limit})$, không bao giờ suy giảm như `OFFSET 100000` và không lặp dòng khi có giao dịch mới chèn vào!)*
