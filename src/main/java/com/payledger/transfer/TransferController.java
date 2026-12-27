package com.payledger.transfer;

import com.payledger.idempotency.IdempotencyFacade;
import com.payledger.idempotency.IdempotencyResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Transfers", description = "Idempotent deposit, transfer, and reversal refund APIs")
public class TransferController {

    private static final String REPLAYED_HEADER = "X-Idempotency-Replayed";

    private final TransferFacade transferFacade;

    public TransferController(TransferFacade transferFacade) {
        this.transferFacade = transferFacade;
    }

    @PostMapping("/deposits")
    @Operation(summary = "Deposit VND into a user wallet (EXTERNAL_SETTLEMENT -> USER_WALLET)")
    public ResponseEntity<TransferResponse> deposit(
            @RequestHeader(IdempotencyFacade.HEADER_NAME) String idempotencyKey,
            @Valid @RequestBody DepositRequest request
    ) {
        return toResponseEntity(transferFacade.deposit(idempotencyKey, request));
    }

    @PostMapping("/transfers")
    @Operation(summary = "Internal wallet-to-wallet transfer with optional fee and ordered row locking")
    public ResponseEntity<TransferResponse> transfer(
            @RequestHeader(IdempotencyFacade.HEADER_NAME) String idempotencyKey,
            @Valid @RequestBody TransferRequest request
    ) {
        return toResponseEntity(transferFacade.transfer(idempotencyKey, request));
    }

    @PostMapping("/transfers/{entryId}/refund")
    @Operation(summary = "Refund an entry via an immutable double-entry reversal")
    public ResponseEntity<TransferResponse> refund(
            @RequestHeader(IdempotencyFacade.HEADER_NAME) String idempotencyKey,
            @PathVariable long entryId
    ) {
        return toResponseEntity(transferFacade.refund(idempotencyKey, entryId));
    }

    private ResponseEntity<TransferResponse> toResponseEntity(IdempotencyResult<TransferResponse> result) {
        return ResponseEntity.status(result.status())
                .header(REPLAYED_HEADER, Boolean.toString(result.replayed()))
                .body(result.body());
    }
}
