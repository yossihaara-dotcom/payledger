# ADR-003: Transactional Outbox & DB-Backed DLQ thay vì Kafka ở MVP

**Status:** Accepted  
**Date:** 2026-12-27  
**Deciders:** Yosi (Architect / Backend Developer)

## Context
Sau khi chuyển tiền thành công, PayLedger cần bắn webhook thông báo sang hệ thống merchant bên ngoài. Nếu gọi HTTP webhook trực tiếp trong `@Transactional`:
- Giữ DB connection bị block khi merchant phản hồi chậm (làm cạn HikariCP pool).
- Nếu DB rollback sau khi gọi HTTP → gửi thông báo sai.
- Nếu HTTP lỗi sau khi DB commit → mất sự kiện.

Đồng thời, máy phát triển local giới hạn phần cứng (**Core i3, RAM thấp, không chạy Docker local**) nên chạy kèm cluster Kafka + ZooKeeper/KRaft là không thực tế.

## Decision
Áp dụng **Transactional Outbox Pattern** hoàn toàn trên MariaDB/MySQL hiện có:
1. Ghi `outbox_events` (`status = PENDING`) trong **cùng 1 DB transaction** với bút toán `journal_entries`.
2. Background relay worker định kỳ claim event đến hạn (`next_attempt_at <= NOW()`), gửi HTTP POST kèm chữ ký **HMAC-SHA256** với connect/read timeout ngắn.
3. Khi lỗi: áp dụng **Exponential Backoff + Jitter** (`2s → 4s → 8s → ...`). Vượt `max_attempts` (mặc định 5) chuyển sang **`DEAD` (DLQ)**.
4. Cung cấp API `/api/v1/outbox/dead-letters` và `/api/v1/outbox/{eventId}/replay`.
5. Đặt việc phát hành event sau interface `EventPublisher` để sẵn sàng cắm Kafka/RabbitMQ sau này mà không sửa lõi `transfer`.

## Options Considered

### Option A: Kafka / RabbitMQ ngay từ đầu
| Dimension | Assessment |
|---|---|
| Complexity | High |
| Local RAM Cost | Very High (không phù hợp Core i3) |
| Reliability | High (nhưng vẫn cần Outbox để tránh dual-write!) |

### Option B: DB-Backed Transactional Outbox + DLQ *(Chọn)*
| Dimension | Assessment |
|---|---|
| Complexity | Low–Medium |
| Local RAM Cost | Zero (dùng chung MariaDB sẵn có) |
| Reliability | High (ACID local + at-least-once + DLQ replay) |

## Consequences
- **Ưu:** Loại bỏ hoàn toàn bài toán dual-write, không tốn thêm RAM/hạ tầng, thể hiện rõ hiểu biết cốt lõi về Event-Driven Reliability.
- **Nhược / Giới hạn:** Polling bảng `outbox_events` có độ trễ vài giây và phù hợp tải vừa (< vài trăm event/giây).
- **Evolution Path:** Khi scale cao, thay relay worker bằng **Debezium CDC** hoặc đẩy sang Kafka topic thông qua interface `EventPublisher`.

## Action Items
1. [ ] Viết `OutboxRelayWorker` với Exponential Backoff + Jitter + timeout 5s.
2. [ ] Ghi lịch sử từng lần gửi vào bảng `webhook_deliveries`.
3. [ ] Viết test xác minh 5 lần fail → `DEAD` → gọi `/replay` → `PUBLISHED`.
