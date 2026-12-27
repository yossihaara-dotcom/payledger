package com.payledger.ledger;

import java.time.Instant;

public record JournalLineDto(
        long id,
        long entryId,
        EntryDirection direction,
        long amountMinor,
        Instant createdAt
) {
}
