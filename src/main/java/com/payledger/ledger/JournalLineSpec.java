package com.payledger.ledger;

public record JournalLineSpec(
        long accountId,
        EntryDirection direction,
        long amountMinor
) {
}
