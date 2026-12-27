package com.payledger.webhook;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record InboundWebhookRequest(
        @NotBlank @Size(max = 128) String transactionId,
        @NotNull Long accountId,
        @NotNull @Min(1) Long amountMinor,
        @Size(max = 300) String description
) {
}
