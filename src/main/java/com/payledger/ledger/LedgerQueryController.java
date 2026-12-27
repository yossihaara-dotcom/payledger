package com.payledger.ledger;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class LedgerQueryController {

    private final LedgerFacade ledgerFacade;

    public LedgerQueryController(LedgerFacade ledgerFacade) {
        this.ledgerFacade = ledgerFacade;
    }

    @GetMapping("/accounts/{accountId}/entries")
    @Tag(name = "Accounts", description = "Wallet & ledger account management")
    @Operation(summary = "Account statement using Keyset/Cursor pagination")
    public ResponseEntity<CursorPage<JournalLineDto>> getAccountEntries(
            @PathVariable long accountId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit
    ) {
        return ResponseEntity.ok(ledgerFacade.getAccountStatement(accountId, cursor, limit));
    }

    @GetMapping("/ledger/reconcile")
    @Tag(name = "Ledger", description = "Ledger auditing and reconciliation")
    @Operation(summary = "Verify SUM(DEBIT) == SUM(CREDIT) and account balance consistency")
    public ResponseEntity<ReconcileResponse> reconcile() {
        return ResponseEntity.ok(ledgerFacade.reconcile());
    }
}
