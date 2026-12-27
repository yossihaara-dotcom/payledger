package com.payledger;

import com.payledger.account.AccountDto;
import com.payledger.account.AccountFacade;
import com.payledger.account.AccountType;
import com.payledger.account.CreateAccountRequest;
import com.payledger.ledger.CursorPage;
import com.payledger.ledger.EntryDirection;
import com.payledger.ledger.EntryType;
import com.payledger.ledger.JournalLineDto;
import com.payledger.ledger.JournalLineSpec;
import com.payledger.ledger.LedgerFacade;
import com.payledger.ledger.PostJournalEntryCommand;
import com.payledger.shared.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class PayLedgerIntegrationTests {

    @Autowired
    private AccountFacade accountFacade;

    @Autowired
    private LedgerFacade ledgerFacade;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void bootstrapsSystemAccountsAndEnforcesDoubleEntryAndKeysetPagination() {
        AccountDto external = accountFacade.getByCode(AccountFacade.SYSTEM_EXTERNAL_SETTLEMENT_CODE);
        AccountDto fees = accountFacade.getByCode(AccountFacade.SYSTEM_FEES_CODE);
        assertThat(external.accountType()).isEqualTo(AccountType.EXTERNAL_SETTLEMENT);
        assertThat(fees.accountType()).isEqualTo(AccountType.SYSTEM_FEES);

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AccountDto alice = accountFacade.createUserWallet(
                new CreateAccountRequest("WALLET_ALICE_" + suffix, "alice-" + suffix, AccountType.USER_WALLET, "VND")
        );
        AccountDto bob = accountFacade.createUserWallet(
                new CreateAccountRequest("WALLET_BOB_" + suffix, "bob-" + suffix, AccountType.USER_WALLET, "VND")
        );

        // Deposit 100,000 VND to Alice
        ledgerFacade.postEntry(new PostJournalEntryCommand(
                "DEP-" + suffix,
                EntryType.DEPOSIT,
                null,
                "Initial deposit",
                List.of(
                        new JournalLineSpec(external.id(), EntryDirection.DEBIT, 100_000L),
                        new JournalLineSpec(alice.id(), EntryDirection.CREDIT, 100_000L)
                )
        ));

        // Transfer 30,000 VND + 1,000 fee from Alice to Bob
        ledgerFacade.postEntry(new PostJournalEntryCommand(
                "TRF-1-" + suffix,
                EntryType.TRANSFER,
                null,
                "Transfer #1",
                List.of(
                        new JournalLineSpec(alice.id(), EntryDirection.DEBIT, 31_000L),
                        new JournalLineSpec(bob.id(), EntryDirection.CREDIT, 30_000L),
                        new JournalLineSpec(fees.id(), EntryDirection.CREDIT, 1_000L)
                )
        ));

        // Another transfer 10,000 VND so Alice has 3 journal lines total
        ledgerFacade.postEntry(new PostJournalEntryCommand(
                "TRF-2-" + suffix,
                EntryType.TRANSFER,
                null,
                "Transfer #2",
                List.of(
                        new JournalLineSpec(alice.id(), EntryDirection.DEBIT, 10_000L),
                        new JournalLineSpec(bob.id(), EntryDirection.CREDIT, 10_000L)
                )
        ));

        // Attempt overdraft on Alice (remaining 59,000) -> must fail with 409 and NOT change balance
        assertThatThrownBy(() -> ledgerFacade.postEntry(new PostJournalEntryCommand(
                "TRF-OVER-" + suffix,
                EntryType.TRANSFER,
                null,
                "Overdraft attempt",
                List.of(
                        new JournalLineSpec(alice.id(), EntryDirection.DEBIT, 60_000L),
                        new JournalLineSpec(bob.id(), EntryDirection.CREDIT, 60_000L)
                )
        )))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo("INSUFFICIENT_FUNDS");
                });

        assertThat(accountFacade.getById(alice.id()).balanceMinor()).isEqualTo(59_000L);
        assertThat(accountFacade.getById(bob.id()).balanceMinor()).isEqualTo(40_000L);

        // Verify Keyset Pagination across 2 pages (limit=2 -> 2 items then 1 item, zero overlap)
        CursorPage<JournalLineDto> page1 = ledgerFacade.getAccountStatement(alice.id(), null, 2);
        assertThat(page1.items()).hasSize(2);
        assertThat(page1.hasNext()).isTrue();
        assertThat(page1.nextCursor()).isNotBlank();

        CursorPage<JournalLineDto> page2 = ledgerFacade.getAccountStatement(alice.id(), page1.nextCursor(), 2);
        assertThat(page2.items()).hasSize(1);
        assertThat(page2.hasNext()).isFalse();
        assertThat(page2.nextCursor()).isNull();

        List<Long> page1Ids = page1.items().stream().map(JournalLineDto::id).toList();
        assertThat(page1Ids).doesNotContain(page2.items().get(0).id());

        // Global ledger invariant: 0 unbalanced entries across the entire DB
        Integer unbalancedCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT entry_id
                    FROM journal_lines
                    GROUP BY entry_id
                    HAVING SUM(CASE WHEN direction = 'DEBIT' THEN amount_minor ELSE 0 END)
                        <> SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE 0 END)
                ) t
                """, Integer.class);
        assertThat(unbalancedCount).isZero();
    }
}
