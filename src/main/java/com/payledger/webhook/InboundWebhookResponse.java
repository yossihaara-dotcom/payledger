package com.payledger.webhook;

public record InboundWebhookResponse(
        String status,
        String provider,
        String transactionId,
        Long entryId,
        boolean duplicate
) {
}
