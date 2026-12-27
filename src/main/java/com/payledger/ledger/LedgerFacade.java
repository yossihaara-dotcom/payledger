package com.payledger.ledger;

public interface LedgerFacade {

    /**
     * Atomically validates SUM(DEBIT) == SUM(CREDIT), locks all participating accounts
     * in ascending ID order, updates balances, and appends immutable journal entry & lines.
     */
    PostedEntryDto postEntry(PostJournalEntryCommand command);

    /**
     * Returns full journal entry metadata and lines (used for reversal/refund entries).
     */
    JournalEntryDetailDto getEntryDetail(long entryId);

    /**
     * Returns account journal lines in reverse chronological order using Keyset Pagination.
     */
    CursorPage<JournalLineDto> getAccountStatement(long accountId, String cursor, int limit);

    /**
     * Audits double-entry invariant SUM(DEBIT)==SUM(CREDIT) and cached account balances.
     */
    ReconcileResponse reconcile();
}
