package com.payledger.ledger.internal;

import com.payledger.account.AccountFacade;
import com.payledger.ledger.CursorPage;
import com.payledger.ledger.EntryDirection;
import com.payledger.ledger.JournalEntryDetailDto;
import com.payledger.ledger.JournalLineDto;
import com.payledger.ledger.JournalLineSpec;
import com.payledger.ledger.LedgerFacade;
import com.payledger.ledger.PostJournalEntryCommand;
import com.payledger.ledger.PostedEntryDto;
import com.payledger.ledger.ReconcileResponse;
import com.payledger.shared.ApiException;
import com.payledger.shared.TimeConfig;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class LedgerService implements LedgerFacade {

    private static final int MIN_LIMIT = 1;
    private static final int MAX_LIMIT = 100;

    private final JournalEntryRepository entryRepository;
    private final JournalLineRepository lineRepository;
    private final AccountFacade accountFacade;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public LedgerService(
            JournalEntryRepository entryRepository,
            JournalLineRepository lineRepository,
            AccountFacade accountFacade,
            JdbcTemplate jdbcTemplate,
            Clock clock
    ) {
        this.entryRepository = entryRepository;
        this.lineRepository = lineRepository;
        this.accountFacade = accountFacade;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @Override
    @Transactional
    public PostedEntryDto postEntry(PostJournalEntryCommand command) {
        validateCommand(command);

        if (entryRepository.existsByReferenceCode(command.referenceCode())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DUPLICATE_REFERENCE_CODE",
                    "Journal entry reference code already exists: " + command.referenceCode()
            );
        }
        if (command.reversesEntryId() != null && entryRepository.existsByReversesEntryId(command.reversesEntryId())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ENTRY_ALREADY_REVERSED",
                    "Journal entry has already been reversed: " + command.reversesEntryId()
            );
        }

        Map<Long, Long> netDeltas = computeAndVerifyBalancedDeltas(command.lines());

        // Lock all accounts in ascending ID order & validate balance/status invariants first
        accountFacade.applyNetDeltasOrdered(netDeltas);

        Instant now = TimeConfig.nowMicros(clock);
        JournalEntryEntity entry = entryRepository.save(new JournalEntryEntity(
                command.referenceCode().trim(),
                command.entryType(),
                command.reversesEntryId(),
                command.description(),
                now
        ));

        List<JournalLineEntity> lines = new ArrayList<>(command.lines().size());
        for (JournalLineSpec spec : command.lines()) {
            lines.add(new JournalLineEntity(
                    entry.getId(),
                    spec.accountId(),
                    spec.direction(),
                    spec.amountMinor(),
                    now
            ));
        }
        lineRepository.saveAll(lines);

        return new PostedEntryDto(
                entry.getId(),
                entry.getReferenceCode(),
                entry.getEntryType(),
                entry.getStatus(),
                entry.getCreatedAt()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public JournalEntryDetailDto getEntryDetail(long entryId) {
        JournalEntryEntity entry = entryRepository.findById(entryId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "ENTRY_NOT_FOUND",
                        "Journal entry not found: " + entryId
                ));
        List<JournalLineSpec> lines = lineRepository.findByEntryIdOrderByIdAsc(entryId).stream()
                .map(l -> new JournalLineSpec(l.getAccountId(), l.getDirection(), l.getAmountMinor()))
                .toList();
        return new JournalEntryDetailDto(
                entry.getId(),
                entry.getReferenceCode(),
                entry.getEntryType(),
                entry.getStatus(),
                entry.getReversesEntryId(),
                entry.getDescription(),
                entry.getCreatedAt(),
                lines
        );
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<JournalLineDto> getAccountStatement(long accountId, String cursor, int limit) {
        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_LIMIT",
                    "limit must be between " + MIN_LIMIT + " and " + MAX_LIMIT
            );
        }
        // Fail fast with 404 if account does not exist
        accountFacade.getById(accountId);

        PageRequest pageRequest = PageRequest.of(0, limit + 1);
        List<JournalLineEntity> rows;
        if (cursor == null || cursor.isBlank()) {
            rows = lineRepository.findFirstPageByAccount(accountId, pageRequest);
        } else {
            CursorCodec.DecodedCursor decoded = CursorCodec.decode(cursor.trim());
            rows = lineRepository.findNextPageByAccount(accountId, decoded.createdAt(), decoded.id(), pageRequest);
        }

        boolean hasNext = rows.size() > limit;
        List<JournalLineEntity> pageItems = hasNext ? rows.subList(0, limit) : rows;
        List<JournalLineDto> dtos = pageItems.stream()
                .map(l -> new JournalLineDto(
                        l.getId(),
                        l.getEntryId(),
                        l.getDirection(),
                        l.getAmountMinor(),
                        l.getCreatedAt()
                ))
                .toList();

        String nextCursor = null;
        if (hasNext && !pageItems.isEmpty()) {
            JournalLineEntity last = pageItems.get(pageItems.size() - 1);
            nextCursor = CursorCodec.encode(last.getCreatedAt(), last.getId());
        }
        return new CursorPage<>(dtos, nextCursor, hasNext);
    }

    @Override
    @Transactional(readOnly = true)
    public ReconcileResponse reconcile() {
        Integer unbalanced = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT entry_id
                    FROM journal_lines
                    GROUP BY entry_id
                    HAVING SUM(CASE WHEN direction = 'DEBIT' THEN amount_minor ELSE 0 END)
                        <> SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE 0 END)
                ) u
                """, Integer.class);

        Integer mismatched = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM ledger_accounts a
                LEFT JOIN (
                    SELECT account_id,
                           SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE -amount_minor END) AS calc_balance
                    FROM journal_lines
                    GROUP BY account_id
                ) l ON l.account_id = a.id
                WHERE a.balance_minor <> COALESCE(l.calc_balance, 0)
                """, Integer.class);

        int unbalancedCount = unbalanced != null ? unbalanced : 0;
        int mismatchedCount = mismatched != null ? mismatched : 0;
        return new ReconcileResponse(
                unbalancedCount == 0 && mismatchedCount == 0,
                unbalancedCount,
                mismatchedCount,
                TimeConfig.nowMicros(clock)
        );
    }

    private void validateCommand(PostJournalEntryCommand command) {
        if (command == null || command.referenceCode() == null || command.referenceCode().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENTRY", "referenceCode is required");
        }
        if (command.entryType() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENTRY", "entryType is required");
        }
        if (command.lines() == null || command.lines().size() < 2) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_ENTRY_LINES",
                    "A double-entry journal entry must contain at least 2 lines"
            );
        }
    }

    private Map<Long, Long> computeAndVerifyBalancedDeltas(List<JournalLineSpec> lines) {
        long totalDebit = 0L;
        long totalCredit = 0L;
        Map<Long, Long> netDeltas = new HashMap<>();

        for (JournalLineSpec line : lines) {
            if (line == null || line.direction() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENTRY_LINE", "Line direction is required");
            }
            if (line.amountMinor() <= 0) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_AMOUNT",
                        "Journal line amountMinor must be greater than 0"
                );
            }
            if (line.direction() == EntryDirection.DEBIT) {
                totalDebit = Math.addExact(totalDebit, line.amountMinor());
                netDeltas.merge(line.accountId(), -line.amountMinor(), Math::addExact);
            } else {
                totalCredit = Math.addExact(totalCredit, line.amountMinor());
                netDeltas.merge(line.accountId(), line.amountMinor(), Math::addExact);
            }
        }

        if (totalDebit != totalCredit) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "UNBALANCED_JOURNAL_ENTRY",
                    "SUM(DEBIT)=" + totalDebit + " does not equal SUM(CREDIT)=" + totalCredit
            );
        }
        return netDeltas;
    }
}
