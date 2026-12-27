package com.payledger.ledger;

import java.time.Instant;

public record PostedEntryDto(
        long entryId,
        String referenceCode,
        EntryType entryType,
        String status,
        Instant createdAt
) {
}
