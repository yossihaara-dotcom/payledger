package com.payledger.account.internal;

import com.payledger.account.AccountDto;
import com.payledger.account.AccountFacade;
import com.payledger.account.AccountType;
import com.payledger.account.CreateAccountRequest;
import com.payledger.shared.ApiException;
import com.payledger.shared.Money;
import com.payledger.shared.TimeConfig;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Service
public class AccountService implements AccountFacade {

    private final LedgerAccountRepository accountRepository;
    private final Clock clock;

    public AccountService(LedgerAccountRepository accountRepository, Clock clock) {
        this.accountRepository = accountRepository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public AccountDto createUserWallet(CreateAccountRequest request) {
        if (request.accountType() != AccountType.USER_WALLET) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_ACCOUNT_TYPE",
                    "Only USER_WALLET accounts can be created via public API"
            );
        }
        String code = request.code().trim();
        if (accountRepository.existsByCode(code)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ACCOUNT_CODE_EXISTS",
                    "Account code already exists: " + code
            );
        }
        String rawCurrency = (request.currency() == null || request.currency().isBlank())
                ? Money.DEFAULT_CURRENCY
                : request.currency();
        // Reuse Money value object to strictly enforce VND in MVP
        Money validated = new Money(0L, rawCurrency);

        LedgerAccountEntity entity = new LedgerAccountEntity(
                code,
                request.ownerId().trim(),
                AccountType.USER_WALLET,
                validated.currency(),
                TimeConfig.nowMicros(clock)
        );
        return toDto(accountRepository.save(entity));
    }

    @Override
    @Transactional(readOnly = true)
    public AccountDto getById(long accountId) {
        LedgerAccountEntity entity = accountRepository.findById(accountId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "ACCOUNT_NOT_FOUND",
                        "Account not found: " + accountId
                ));
        return toDto(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public AccountDto getByCode(String code) {
        LedgerAccountEntity entity = accountRepository.findByCode(code)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "ACCOUNT_NOT_FOUND",
                        "Account not found for code: " + code
                ));
        return toDto(entity);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyNetDeltasOrdered(Map<Long, Long> netDeltasByAccountId) {
        if (netDeltasByAccountId == null || netDeltasByAccountId.isEmpty()) {
            return;
        }
        List<Long> sortedIds = new ArrayList<>(netDeltasByAccountId.keySet());
        Collections.sort(sortedIds);

        List<LedgerAccountEntity> locked = accountRepository.findAllByIdInForUpdateOrdered(sortedIds);
        if (locked.size() != sortedIds.size()) {
            throw new ApiException(
                    HttpStatus.NOT_FOUND,
                    "ACCOUNT_NOT_FOUND",
                    "One or more ledger accounts do not exist"
            );
        }

        Instant now = TimeConfig.nowMicros(clock);
        for (LedgerAccountEntity account : locked) {
            long delta = netDeltasByAccountId.get(account.getId());
            if (delta != 0L) {
                account.applyNetDelta(delta, now);
            }
        }
        accountRepository.saveAll(locked);
    }

    @Transactional
    public void ensureSystemAccount(String code, AccountType type) {
        if (!accountRepository.existsByCode(code)) {
            accountRepository.save(new LedgerAccountEntity(
                    code,
                    "SYSTEM",
                    type,
                    Money.DEFAULT_CURRENCY,
                    TimeConfig.nowMicros(clock)
            ));
        }
    }

    private AccountDto toDto(LedgerAccountEntity e) {
        return new AccountDto(
                e.getId(),
                e.getCode(),
                e.getOwnerId(),
                e.getAccountType(),
                e.getCurrency(),
                e.getStatus(),
                e.getBalanceMinor(),
                e.getCreatedAt()
        );
    }
}
