package com.payledger.outbox;

import java.util.List;

public interface OutboxFacade {

    /**
     * Persists an outbox event inside the caller's active DB transaction (prevents dual-write).
     */
    String enqueue(String aggregateType, String aggregateId, String eventType, Object payload);

    /**
     * Polls due PENDING events and dispatches them via registered EventPublisher beans.
     * Returns number of processed events in this cycle.
     */
    int processDueEvents(int batchSize);

    List<OutboxEventDto> listDeadLetters(int limit);

    OutboxEventDto replay(String eventId);
}
