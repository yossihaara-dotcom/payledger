package com.payledger.transfer;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record TransferRequest(
        @NotNull Long fromAccountId,
        @NotNull Long toAccountId,
        @NotNull @Min(1) Long amountMinor,
        @Min(0) Long feeMinor,
        @Size(max = 300) String description
) {
    public long effectiveFeeMinor() {
        return feeMinor != null ? feeMinor : 0L;
    }
}
