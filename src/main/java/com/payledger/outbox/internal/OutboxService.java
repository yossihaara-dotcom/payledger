package com.payledger.outbox.internal;

import com.payledger.outbox.EventPublisher;
import com.payledger.outbox.OutboxEventDto;
import com.payledger.outbox.OutboxFacade;
import com.payledger.outbox.OutboxStatus;
import com.payledger.shared.ApiException;
import com.payledger.shared.TimeConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OutboxService implements OutboxFacade {

    private static final Logger log = LoggerFactory.getLogger(OutboxService.class);
    private static final int DEFAULT_MAX_ATTEMPTS = 5;
    private static final int MAX_ERROR_LEN = 480;

    private final OutboxEventRepository repository;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final List<EventPublisher> publishers;
    private final Clock clock;

    public OutboxService(
            OutboxEventRepository repository,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            List<EventPublisher> publishers,
            Clock clock
    ) {
        this.repository = repository;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.publishers = publishers;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public String enqueue(String aggregateType, String aggregateId, String eventType, Object payload) {
        String eventId = "evt_" + UUID.randomUUID().toString().replace("-", "");
        String payloadJson = objectMapper.writeValueAsString(payload);
        Instant now = TimeConfig.nowMicros(clock);
        repository.save(new OutboxEventEntity(
                eventId,
                aggregateType,
                aggregateId,
                eventType,
                payloadJson,
                DEFAULT_MAX_ATTEMPTS,
                now
        ));
        return eventId;
    }

    @Override
    public int processDueEvents(int batchSize) {
        int clamped = Math.max(1, Math.min(batchSize, 100));
        Instant now = TimeConfig.nowMicros(clock);
        List<OutboxEventEntity> candidates = repository.findDueEvents(
                OutboxStatus.PENDING,
                now,
                PageRequest.of(0, clamped)
        );

        int processed = 0;
        for (OutboxEventEntity candidate : candidates) {
            // Atomic claim: prevents duplicate dispatch if multiple workers poll concurrently
            int claimed = jdbcTemplate.update("""
                    UPDATE outbox_events
                    SET status = 'PROCESSING', updated_at = ?
                    WHERE id = ? AND status = 'PENDING'
                    """, Timestamp.from(now), candidate.getId());
            if (claimed != 1) {
                continue;
            }
            dispatchSingle(candidate);
            processed++;
        }
        return processed;
    }

    @Override
    @Transactional(readOnly = true)
    public List<OutboxEventDto> listDeadLetters(int limit) {
        int clamped = Math.max(1, Math.min(limit, 100));
        return repository.findByStatusOrderByUpdatedAtDescIdDesc(OutboxStatus.DEAD, PageRequest.of(0, clamped))
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Override
    @Transactional
    public OutboxEventDto replay(String eventId) {
        OutboxEventEntity event = repository.findByEventId(eventId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "OUTBOX_EVENT_NOT_FOUND",
                        "Outbox event not found: " + eventId
                ));
        if (event.getStatus() != OutboxStatus.DEAD) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "EVENT_NOT_IN_DLQ",
                    "Only DEAD events can be replayed (current status=" + event.getStatus() + ")"
            );
        }
        Instant now = TimeConfig.nowMicros(clock);
        event.resetForReplay(now);
        OutboxEventEntity updated = repository.saveAndFlush(event);
        return toDto(updated);
    }

    private void dispatchSingle(OutboxEventEntity candidate) {
        int nextAttempt = candidate.getAttemptCount() + 1;
        OutboxEventDto dto = toDto(candidate);

        EventPublisher.PublishResult overallResult = EventPublisher.PublishResult.ok(200, "no publishers registered");
        if (!publishers.isEmpty()) {
            for (EventPublisher publisher : publishers) {
                try {
                    EventPublisher.PublishResult res = publisher.publish(dto, nextAttempt);
                    if (!res.success()) {
                        overallResult = res;
                        break;
                    }
                    overallResult = res;
                } catch (RuntimeException ex) {
                    overallResult = EventPublisher.PublishResult.failed(null, ex.getMessage());
                    break;
                }
            }
        }

        Instant now = TimeConfig.nowMicros(clock);
        if (overallResult.success()) {
            jdbcTemplate.update("""
                    UPDATE outbox_events
                    SET status = 'PUBLISHED', attempt_count = ?, last_error = NULL, updated_at = ?
                    WHERE id = ?
                    """, nextAttempt, Timestamp.from(now), candidate.getId());
            return;
        }

        String errorMsg = truncate(overallResult.message());
        if (nextAttempt >= candidate.getMaxAttempts()) {
            jdbcTemplate.update("""
                    UPDATE outbox_events
                    SET status = 'DEAD', attempt_count = ?, last_error = ?, updated_at = ?
                    WHERE id = ?
                    """, nextAttempt, errorMsg, Timestamp.from(now), candidate.getId());
            log.warn("Outbox event {} moved to DLQ (DEAD) after {} attempts: {}",
                    candidate.getEventId(), nextAttempt, errorMsg);
        } else {
            Duration delay = BackoffPolicy.computeDelay(nextAttempt);
            Instant nextAt = now.plus(delay);
            jdbcTemplate.update("""
                    UPDATE outbox_events
                    SET status = 'PENDING', attempt_count = ?, next_attempt_at = ?, last_error = ?, updated_at = ?
                    WHERE id = ?
                    """, nextAttempt, Timestamp.from(nextAt), errorMsg, Timestamp.from(now), candidate.getId());
            log.info("Outbox event {} failed attempt {}/{}, retry scheduled in {}ms",
                    candidate.getEventId(), nextAttempt, candidate.getMaxAttempts(), delay.toMillis());
        }
    }

    private String truncate(String msg) {
        if (msg == null || msg.isBlank()) {
            return "Delivery failed";
        }
        return msg.length() <= MAX_ERROR_LEN ? msg : msg.substring(0, MAX_ERROR_LEN);
    }

    private OutboxEventDto toDto(OutboxEventEntity e) {
        return new OutboxEventDto(
                e.getEventId(),
                e.getAggregateType(),
                e.getAggregateId(),
                e.getEventType(),
                e.getPayloadJson(),
                e.getStatus(),
                e.getAttemptCount(),
                e.getMaxAttempts(),
                e.getNextAttemptAt(),
                e.getLastError(),
                e.getCreatedAt(),
                e.getUpdatedAt()
        );
    }
}
