package com.payledger.account;

public enum AccountType {
    USER_WALLET,
    SYSTEM_CLEARING,
    SYSTEM_FEES,
    EXTERNAL_SETTLEMENT;

    public boolean allowsNegativeBalance() {
        return this == EXTERNAL_SETTLEMENT;
    }
}
