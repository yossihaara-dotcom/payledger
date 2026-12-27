package com.payledger.outbox.internal;

import com.payledger.outbox.OutboxStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OutboxEventRepository extends JpaRepository<OutboxEventEntity, Long> {

    Optional<OutboxEventEntity> findByEventId(String eventId);

    @Query("""
            SELECT e FROM OutboxEventEntity e
            WHERE e.status = :status AND e.nextAttemptAt <= :now
            ORDER BY e.nextAttemptAt ASC, e.id ASC
            """)
    List<OutboxEventEntity> findDueEvents(
            @Param("status") OutboxStatus status,
            @Param("now") Instant now,
            Pageable pageable
    );

    List<OutboxEventEntity> findByStatusOrderByUpdatedAtDescIdDesc(OutboxStatus status, Pageable pageable);
}
