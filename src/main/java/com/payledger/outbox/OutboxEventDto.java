package com.payledger.outbox;

import java.time.Instant;

public record OutboxEventDto(
        String eventId,
        String aggregateType,
        String aggregateId,
        String eventType,
        String payloadJson,
        OutboxStatus status,
        int attemptCount,
        int maxAttempts,
        Instant nextAttemptAt,
        String lastError,
        Instant createdAt,
        Instant updatedAt
) {
}
