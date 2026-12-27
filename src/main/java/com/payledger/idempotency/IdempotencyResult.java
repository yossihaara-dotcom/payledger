package com.payledger.idempotency;

public record IdempotencyResult<T>(int status, T body, boolean replayed) {
}
