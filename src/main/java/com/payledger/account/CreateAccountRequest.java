package com.payledger.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateAccountRequest(
        @NotBlank @Size(max = 64) String code,
        @NotBlank @Size(max = 64) String ownerId,
        @NotNull AccountType accountType,
        @Size(min = 3, max = 3) String currency
) {
}
