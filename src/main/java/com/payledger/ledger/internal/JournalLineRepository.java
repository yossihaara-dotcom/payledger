package com.payledger.ledger.internal;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface JournalLineRepository extends JpaRepository<JournalLineEntity, Long> {

    List<JournalLineEntity> findByEntryIdOrderByIdAsc(long entryId);

    @Query("""
            SELECT l FROM JournalLineEntity l
            WHERE l.accountId = :accountId
            ORDER BY l.createdAt DESC, l.id DESC
            """)
    List<JournalLineEntity> findFirstPageByAccount(
            @Param("accountId") long accountId,
            Pageable pageable
    );

    @Query("""
            SELECT l FROM JournalLineEntity l
            WHERE l.accountId = :accountId
              AND (l.createdAt < :cursorCreatedAt
                   OR (l.createdAt = :cursorCreatedAt AND l.id < :cursorId))
            ORDER BY l.createdAt DESC, l.id DESC
            """)
    List<JournalLineEntity> findNextPageByAccount(
            @Param("accountId") long accountId,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorId") long cursorId,
            Pageable pageable
    );
}
