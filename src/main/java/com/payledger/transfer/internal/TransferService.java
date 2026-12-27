package com.payledger.transfer.internal;

import com.payledger.account.AccountDto;
import com.payledger.account.AccountFacade;
import com.payledger.idempotency.IdempotencyExecution;
import com.payledger.idempotency.IdempotencyFacade;
import com.payledger.idempotency.IdempotencyResult;
import com.payledger.ledger.EntryDirection;
import com.payledger.ledger.EntryType;
import com.payledger.ledger.JournalEntryDetailDto;
import com.payledger.ledger.JournalLineSpec;
import com.payledger.ledger.LedgerFacade;
import com.payledger.ledger.PostJournalEntryCommand;
import com.payledger.ledger.PostedEntryDto;
import com.payledger.outbox.OutboxFacade;
import com.payledger.shared.ApiException;
import com.payledger.shared.Money;
import com.payledger.transfer.DepositRequest;
import com.payledger.transfer.TransferFacade;
import com.payledger.transfer.TransferRequest;
import com.payledger.transfer.TransferResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TransferService implements TransferFacade {

    private static final String SCOPE_DEPOSIT = "POST:/api/v1/deposits";
    private static final String SCOPE_TRANSFER = "POST:/api/v1/transfers";
    private static final String SCOPE_REFUND = "POST:/api/v1/transfers/{entryId}/refund";

    private final IdempotencyFacade idempotencyFacade;
    private final AccountFacade accountFacade;
    private final LedgerFacade ledgerFacade;
    private final OutboxFacade outboxFacade;

    public TransferService(
            IdempotencyFacade idempotencyFacade,
            AccountFacade accountFacade,
            LedgerFacade ledgerFacade,
            OutboxFacade outboxFacade
    ) {
        this.idempotencyFacade = idempotencyFacade;
        this.accountFacade = accountFacade;
        this.ledgerFacade = ledgerFacade;
        this.outboxFacade = outboxFacade;
    }

    @Override
    public IdempotencyResult<TransferResponse> deposit(String idempotencyKey, DepositRequest request) {
        return idempotencyFacade.execute(
                idempotencyKey,
                SCOPE_DEPOSIT,
                request,
                TransferResponse.class,
                () -> {
                    Money amount = Money.positiveVnd(request.amountMinor());
                    AccountDto external = accountFacade.getByCode(AccountFacade.SYSTEM_EXTERNAL_SETTLEMENT_CODE);
                    String refCode = newReferenceCode("DEP");

                    PostedEntryDto posted = ledgerFacade.postEntry(new PostJournalEntryCommand(
                            refCode,
                            EntryType.DEPOSIT,
                            null,
                            normalizeDescription(request.description(), "Deposit to account " + request.accountId()),
                            List.of(
                                    new JournalLineSpec(external.id(), EntryDirection.DEBIT, amount.amountMinor()),
                                    new JournalLineSpec(request.accountId(), EntryDirection.CREDIT, amount.amountMinor())
                            )
                    ));

                    TransferResponse response = toResponse(posted, amount.amountMinor(), 0L);
                    outboxFacade.enqueue(
                            "JOURNAL_ENTRY",
                            String.valueOf(posted.entryId()),
                            "DEPOSIT_POSTED",
                            response
                    );
                    return new IdempotencyExecution<>(HttpStatus.CREATED.value(), response);
                }
        );
    }

    @Override
    public IdempotencyResult<TransferResponse> transfer(String idempotencyKey, TransferRequest request) {
        return idempotencyFacade.execute(
                idempotencyKey,
                SCOPE_TRANSFER,
                request,
                TransferResponse.class,
                () -> {
                    if (request.fromAccountId().equals(request.toAccountId())) {
                        throw new ApiException(
                                HttpStatus.BAD_REQUEST,
                                "SELF_TRANSFER_NOT_ALLOWED",
                                "Source and destination accounts must be different"
                        );
                    }
                    Money amount = Money.positiveVnd(request.amountMinor());
                    long feeMinor = request.effectiveFeeMinor();
                    if (feeMinor < 0) {
                        throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FEE", "feeMinor must be >= 0");
                    }
                    long totalDebit = Math.addExact(amount.amountMinor(), feeMinor);

                    List<JournalLineSpec> lines = new ArrayList<>(3);
                    lines.add(new JournalLineSpec(request.fromAccountId(), EntryDirection.DEBIT, totalDebit));
                    lines.add(new JournalLineSpec(request.toAccountId(), EntryDirection.CREDIT, amount.amountMinor()));
                    if (feeMinor > 0) {
                        AccountDto feeAccount = accountFacade.getByCode(AccountFacade.SYSTEM_FEES_CODE);
                        lines.add(new JournalLineSpec(feeAccount.id(), EntryDirection.CREDIT, feeMinor));
                    }

                    String refCode = newReferenceCode("TRF");
                    PostedEntryDto posted = ledgerFacade.postEntry(new PostJournalEntryCommand(
                            refCode,
                            EntryType.TRANSFER,
                            null,
                            normalizeDescription(request.description(),
                                    "Transfer " + request.fromAccountId() + " -> " + request.toAccountId()),
                            lines
                    ));

                    TransferResponse response = toResponse(posted, amount.amountMinor(), feeMinor);
                    outboxFacade.enqueue(
                            "JOURNAL_ENTRY",
                            String.valueOf(posted.entryId()),
                            "TRANSFER_POSTED",
                            response
                    );
                    return new IdempotencyExecution<>(HttpStatus.CREATED.value(), response);
                }
        );
    }

    @Override
    public IdempotencyResult<TransferResponse> refund(String idempotencyKey, long entryId) {
        Map<String, Object> payload = Map.of("entryId", entryId);
        return idempotencyFacade.execute(
                idempotencyKey,
                SCOPE_REFUND,
                payload,
                TransferResponse.class,
                () -> {
                    JournalEntryDetailDto original = ledgerFacade.getEntryDetail(entryId);
                    if (original.entryType() != EntryType.TRANSFER && original.entryType() != EntryType.DEPOSIT) {
                        throw new ApiException(
                                HttpStatus.BAD_REQUEST,
                                "ENTRY_NOT_REFUNDABLE",
                                "Only TRANSFER or DEPOSIT entries can be refunded"
                        );
                    }

                    List<JournalLineSpec> reversedLines = original.lines().stream()
                            .map(line -> new JournalLineSpec(
                                    line.accountId(),
                                    line.direction() == EntryDirection.DEBIT
                                            ? EntryDirection.CREDIT
                                            : EntryDirection.DEBIT,
                                    line.amountMinor()
                            ))
                            .toList();

                    long totalReversed = reversedLines.stream()
                            .filter(l -> l.direction() == EntryDirection.DEBIT)
                            .mapToLong(JournalLineSpec::amountMinor)
                            .reduce(0L, Math::addExact);

                    String refCode = newReferenceCode("RFD");
                    PostedEntryDto posted = ledgerFacade.postEntry(new PostJournalEntryCommand(
                            refCode,
                            EntryType.REFUND,
                            original.entryId(),
                            "Reversal of entry #" + original.entryId(),
                            reversedLines
                    ));

                    TransferResponse response = toResponse(posted, totalReversed, 0L);
                    outboxFacade.enqueue(
                            "JOURNAL_ENTRY",
                            String.valueOf(posted.entryId()),
                            "REFUND_POSTED",
                            response
                    );
                    return new IdempotencyExecution<>(HttpStatus.CREATED.value(), response);
                }
        );
    }

    private String newReferenceCode(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
    }

    private String normalizeDescription(String description, String fallback) {
        return (description == null || description.isBlank()) ? fallback : description.trim();
    }

    private TransferResponse toResponse(PostedEntryDto posted, long amountMinor, long feeMinor) {
        return new TransferResponse(
                posted.entryId(),
                posted.referenceCode(),
                posted.entryType(),
                amountMinor,
                feeMinor,
                posted.status(),
                posted.createdAt()
        );
    }
}
