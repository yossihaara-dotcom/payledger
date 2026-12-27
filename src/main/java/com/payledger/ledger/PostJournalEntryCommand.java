package com.payledger.ledger;

import java.util.List;

public record PostJournalEntryCommand(
        String referenceCode,
        EntryType entryType,
        Long reversesEntryId,
        String description,
        List<JournalLineSpec> lines
) {
}
