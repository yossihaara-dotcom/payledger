package com.payledger.account;

import java.util.Map;

public interface AccountFacade {

    String SYSTEM_EXTERNAL_SETTLEMENT_CODE = "SYS_EXTERNAL_SETTLEMENT";
    String SYSTEM_CLEARING_CODE = "SYS_CLEARING";
    String SYSTEM_FEES_CODE = "SYS_FEES";

    AccountDto createUserWallet(CreateAccountRequest request);

    AccountDto getById(long accountId);

    AccountDto getByCode(String code);

    /**
     * Locks all target accounts strictly in ascending ID order (SELECT ... FOR UPDATE)
     * to prevent deadlocks, validates account status & non-negative balance invariants,
     * and applies net deltas (CREDIT positive, DEBIT negative).
     */
    void applyNetDeltasOrdered(Map<Long, Long> netDeltasByAccountId);
}
