package com.payledger.ledger;

import java.time.Instant;
import java.util.List;

public record JournalEntryDetailDto(
        long entryId,
        String referenceCode,
        EntryType entryType,
        String status,
        Long reversesEntryId,
        String description,
        Instant createdAt,
        List<JournalLineSpec> lines
) {
}
