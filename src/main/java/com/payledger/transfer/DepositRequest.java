package com.payledger.transfer;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record DepositRequest(
        @NotNull Long accountId,
        @NotNull @Min(1) Long amountMinor,
        @Size(max = 300) String description
) {
}
