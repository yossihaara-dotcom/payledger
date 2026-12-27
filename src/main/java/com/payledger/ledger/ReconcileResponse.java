package com.payledger.ledger;

import java.time.Instant;

public record ReconcileResponse(
        boolean balanced,
        int unbalancedEntryCount,
        int mismatchedAccountCount,
        Instant checkedAt
) {
}
