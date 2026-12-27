package com.payledger.idempotency;

import java.util.function.Supplier;

public interface IdempotencyFacade {

    String HEADER_NAME = "Idempotency-Key";

    /**
     * Atomically claims (key, scope) with canonical SHA-256 hash of requestPayload.
     * - If key already completed with matching hash: replays stored status & JSON body.
     * - If key exists with different hash: throws 422 IDEMPOTENCY_KEY_REUSED.
     * - If key is IN_PROGRESS or previously FAILED: throws 409 conflict.
     * - If claimed: executes action and marks key COMPLETED in the same DB transaction.
     */
    <T> IdempotencyResult<T> execute(
            String idempotencyKey,
            String scope,
            Object requestPayload,
            Class<T> responseType,
            Supplier<IdempotencyExecution<T>> action
    );
}
