package com.payledger.transfer;

import com.payledger.idempotency.IdempotencyResult;

public interface TransferFacade {

    IdempotencyResult<TransferResponse> deposit(String idempotencyKey, DepositRequest request);

    IdempotencyResult<TransferResponse> transfer(String idempotencyKey, TransferRequest request);

    IdempotencyResult<TransferResponse> refund(String idempotencyKey, long entryId);
}
