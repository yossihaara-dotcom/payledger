package com.payledger.transfer;

import com.payledger.ledger.EntryType;

import java.time.Instant;

public record TransferResponse(
        long entryId,
        String referenceCode,
        EntryType entryType,
        long amountMinor,
        long feeMinor,
        String status,
        Instant createdAt
) {
}
