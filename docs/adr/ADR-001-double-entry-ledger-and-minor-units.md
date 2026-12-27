# ADR-001: Double-Entry Ledger bất biến & Đơn vị tiền tệ `BIGINT` Minor Units

**Status:** Accepted  
**Date:** 2026-12-27  
**Deciders:** Yosi (Architect / Backend Developer)

## Context
PayLedger mô phỏng lõi ví điện tử và cổng thanh toán. Mọi sai sót về số dư, làm tròn dấu phẩy động (`double`), hoặc mất dấu vết chỉnh sửa (`UPDATE balance`) đều là lỗi nghiêm trọng trong hệ thống tài chính.

## Decision
1. Áp dụng mô hình **Double-Entry Ledger bất biến**:
   - Mọi biến động tiền đều tạo 1 `journal_entries` + ≥ 2 `journal_lines` (`DEBIT`/`CREDIT`, `amount_minor > 0`).
   - Bất biến bắt buộc: **`SUM(DEBIT) == SUM(CREDIT)`** cho mỗi `entry_id`.
   - Hoàn tiền / điều chỉnh **không được sửa hoặc xóa** bút toán cũ — luôn ghi 1 **Reversal Entry** mới.
2. Lưu toàn bộ số tiền bằng **`BIGINT` minor units** (`VND` nguyên), tuyệt đối cấm `double`/`float`.
3. Lưu thêm cột `balance_minor` trên `ledger_accounts` làm *read-optimized snapshot* (cập nhật trong cùng 1 transaction với `journal_lines`) và có API `/api/v1/ledger/reconcile` đối chiếu định kỳ.

## Options Considered

### Option A: `UPDATE wallets SET balance = balance - x` đơn giản
| Dimension | Assessment |
|---|---|
| Complexity | Low |
| Auditability | Low (không truy vết được nguyên nhân lệch tiền) |
| Reconciliation | Rất khó |

**Pros:** Ít bảng, code nhanh.  
**Cons:** Không thể chứng minh nguồn gốc số dư, dễ sai lệch âm thầm khi có bug.

### Option B: Double-Entry Ledger (`journal_entries` + `journal_lines`) + `balance_minor` snapshot *(Chọn)*
| Dimension | Assessment |
|---|---|
| Complexity | Medium |
| Auditability | High (chuẩn kế toán, immutable) |
| Read Performance | High (nhờ `balance_minor` cached + composite index) |

**Pros:** Truy vết 100%, tự kiểm toán bằng Reconciliation Job, chứng minh tư duy backend tài chính rõ rệt.  
**Cons:** Tốn thêm 2 bảng và cần đảm bảo cập nhật `balance_minor` luôn đồng bộ trong cùng transaction.

## Consequences
- Dễ dàng chứng minh toàn vẹn dữ liệu trong phỏng vấn & bằng JUnit concurrency stress test.
- Mọi tính năng mới (`REFUND`, `FEE`, `ADJUSTMENT`) bắt buộc đi qua `LedgerService` thay vì sửa trực tiếp `ledger_accounts`.

## Action Items
1. [ ] Cài đặt constraint `CHECK (amount_minor > 0)` và `UNIQUE(reverses_entry_id)` trong Flyway `V1`.
2. [ ] Viết ArchUnit test cấm `double`/`float` trong `ledger` & `transfer`.
3. [ ] Viết endpoint & test `/api/v1/ledger/reconcile`.
