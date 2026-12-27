# ADR-002: Atomic Idempotency Claim & Ordered Row Locking

**Status:** Accepted  
**Date:** 2026-12-27  
**Deciders:** Yosi (Architect / Backend Developer)

## Context
Trong luồng chuyển tiền & nạp tiền:
- Mạng chập chờn khiến client retry cùng 1 request (có thể gửi song song 2–5 request trùng tại cùng mili-giây).
- 2 người dùng A và B cùng lúc chuyển tiền ngược chiều (`A → B` và `B → A`) dễ gây **Deadlock** trên InnoDB row-level locks.

## Decision
1. **Atomic Idempotency Claim (chống TOCTOU):**
   - Dùng `PRIMARY KEY (idempotency_key, scope)` trên bảng `idempotency_keys` để DB chọn duy nhất 1 request thắng — tuyệt đối không `SELECT` rồi mới `INSERT`.
   - Lưu `request_hash` (SHA-256 của canonical payload):
     - Trùng key + **khác payload** → trả **`422 IDEMPOTENCY_KEY_REUSED`**.
     - Trùng key + **`IN_PROGRESS`** → trả **`409 Conflict`**.
     - Trùng key + **`COMPLETED`** + khớp payload → **replay** đúng `response_status` và `response_body_json` đã lưu.
   - Giữ key tối thiểu **30 ngày** (dài hơn mọi chu kỳ retry DLQ).
2. **Ordered Row Locking (chống Deadlock):**
   - Trước khi ghi bút toán, sắp xếp danh sách `account_id` tăng dần (`Collections.sort`) rồi mới chạy `SELECT ... FROM ledger_accounts WHERE id IN (...) ORDER BY id ASC FOR UPDATE`.
   - Phá vỡ hoàn toàn điều kiện **Circular Wait** của Coffman.

## Options Considered

### Option A: `SELECT` check key trước + khóa theo thứ tự `(from, to)`
- **Cons:** Dính race condition TOCTOU khi 2 request đến cùng lúc; gây Deadlock ngay khi `A→B` và `B→A` chạy song song.

### Option B: Unique-constraint atomic claim + Ordered Locking `id ASC` *(Chọn)*
- **Pros:** Đúng tuyệt đối ngay cả khi chạy nhiều instance Spring Boot; độ trễ lock ngắn; test được bằng stress test thật trên MariaDB.
- **Cons:** Cần bảng `idempotency_keys` và job dọn key hết hạn sau 30 ngày.

## Consequences
- Đảm bảo 0% double-charge và 0 deadlock trong mọi kịch bản retry/chuyển chéo.
- Client bắt buộc sinh `Idempotency-Key` ổn định theo *ý định giao dịch* (không sinh UUID mới ở mỗi lần retry).

## Action Items
1. [ ] Triển khai `IdempotencyService` dùng `REQUIRES_NEW` hoặc transaction claim riêng hợp lý trước khi chạy `TransferService`.
2. [ ] Viết stress test 20 luồng chuyển ngược chiều `A ↔ B` và 20 luồng bắn trùng `Idempotency-Key` trên DB thật.
