package com.payledger.idempotency;

public record IdempotencyExecution<T>(int status, T body) {
}
