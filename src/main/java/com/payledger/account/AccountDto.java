package com.payledger.account;

import java.time.Instant;

public record AccountDto(
        long id,
        String code,
        String ownerId,
        AccountType accountType,
        String currency,
        AccountStatus status,
        long balanceMinor,
        Instant createdAt
) {
}
