package com.payledger.ledger.internal;

import com.payledger.account.AccountDto;
import com.payledger.account.AccountFacade;
import com.payledger.account.AccountStatus;
import com.payledger.account.AccountType;
import com.payledger.ledger.EntryDirection;
import com.payledger.ledger.EntryType;
import com.payledger.ledger.JournalLineSpec;
import com.payledger.ledger.PostJournalEntryCommand;
import com.payledger.shared.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LedgerServiceUnitTests {

    private JournalEntryRepository entryRepository;
    private JournalLineRepository lineRepository;
    private AccountFacade accountFacade;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        entryRepository = mock(JournalEntryRepository.class);
        lineRepository = mock(JournalLineRepository.class);
        accountFacade = mock(AccountFacade.class);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-27T12:00:00.123456Z"), ZoneOffset.UTC);
        ledgerService = new LedgerService(entryRepository, lineRepository, accountFacade, mock(JdbcTemplate.class), fixedClock);
    }

    @Test
    void rejectsUnbalancedEntryWith422() {
        var cmd = new PostJournalEntryCommand(
                "REF-UNBAL-1",
                EntryType.TRANSFER,
                null,
                "broken entry",
                List.of(
                        new JournalLineSpec(1L, EntryDirection.DEBIT, 50_000L),
                        new JournalLineSpec(2L, EntryDirection.CREDIT, 49_000L)
                )
        );

        assertThatThrownBy(() -> ledgerService.postEntry(cmd))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(api.getCode()).isEqualTo("UNBALANCED_JOURNAL_ENTRY");
                });

        verify(accountFacade, never()).applyNetDeltasOrdered(any());
        verify(entryRepository, never()).save(any());
    }

    @Test
    void rejectsNonPositiveAmount() {
        var cmd = new PostJournalEntryCommand(
                "REF-ZERO-1",
                EntryType.DEPOSIT,
                null,
                "zero amount",
                List.of(
                        new JournalLineSpec(1L, EntryDirection.DEBIT, 0L),
                        new JournalLineSpec(2L, EntryDirection.CREDIT, 0L)
                )
        );

        assertThatThrownBy(() -> ledgerService.postEntry(cmd))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("INVALID_AMOUNT"));
    }

    @Test
    void postsBalancedEntryAndComputesExactNetDeltas() {
        when(entryRepository.existsByReferenceCode("REF-DEP-1")).thenReturn(false);
        when(entryRepository.save(any(JournalEntryEntity.class))).thenAnswer(inv -> {
            JournalEntryEntity entity = inv.getArgument(0);
            ReflectionTestUtils.setField(entity, "id", 10L);
            return entity;
        });

        var cmd = new PostJournalEntryCommand(
                "REF-DEP-1",
                EntryType.TRANSFER,
                null,
                "transfer with fee",
                List.of(
                        new JournalLineSpec(1L, EntryDirection.DEBIT, 31_000L),
                        new JournalLineSpec(2L, EntryDirection.CREDIT, 30_000L),
                        new JournalLineSpec(3L, EntryDirection.CREDIT, 1_000L)
                )
        );

        var result = ledgerService.postEntry(cmd);

        assertThat(result.entryId()).isEqualTo(10L);
        assertThat(result.referenceCode()).isEqualTo("REF-DEP-1");
        assertThat(result.status()).isEqualTo("POSTED");
        verify(accountFacade).applyNetDeltasOrdered(Map.of(1L, -31_000L, 2L, 30_000L, 3L, 1_000L));
        verify(lineRepository).saveAll(anyList());
    }

    @Test
    void rejectsMalformedCursorWith400() {
        when(accountFacade.getById(1L)).thenReturn(new AccountDto(
                1L, "W1", "u1", AccountType.USER_WALLET, "VND", AccountStatus.ACTIVE, 0L,
                Instant.parse("2026-12-27T12:00:00Z")
        ));

        assertThatThrownBy(() -> ledgerService.getAccountStatement(1L, "not-valid-base64!!!", 20))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getCode()).isEqualTo("INVALID_CURSOR");
                });
    }
}
