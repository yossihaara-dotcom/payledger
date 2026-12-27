package com.payledger.idempotency.internal;

import com.payledger.idempotency.IdempotencyExecution;
import com.payledger.idempotency.IdempotencyFacade;
import com.payledger.idempotency.IdempotencyResult;
import com.payledger.shared.ApiException;
import com.payledger.shared.TimeConfig;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.Supplier;

@Service
public class IdempotencyService implements IdempotencyFacade {

    private static final int MIN_KEY_LENGTH = 8;
    private static final int MAX_KEY_LENGTH = 128;
    private static final Duration RETENTION_TTL = Duration.ofDays(30);

    private final IdempotencyClaimStore claimStore;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public IdempotencyService(
            IdempotencyClaimStore claimStore,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        this.claimStore = claimStore;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public <T> IdempotencyResult<T> execute(
            String rawKey,
            String scope,
            Object requestPayload,
            Class<T> responseType,
            Supplier<IdempotencyExecution<T>> action
    ) {
        String key = validateKey(rawKey);
        String requestHash = hashPayload(requestPayload);
        Instant now = TimeConfig.nowMicros(clock);
        Instant expiresAt = now.plus(RETENTION_TTL);

        boolean claimed = claimStore.tryClaim(key, scope, requestHash, now, expiresAt);
        if (!claimed) {
            return handleExisting(key, scope, requestHash, responseType);
        }

        try {
            IdempotencyExecution<T> execution = transactionTemplate.execute(status -> {
                IdempotencyExecution<T> res = action.get();
                String responseJson = serialize(res.body());
                claimStore.markCompleted(key, scope, res.status(), responseJson, TimeConfig.nowMicros(clock));
                return res;
            });
            return new IdempotencyResult<>(execution.status(), execution.body(), false);
        } catch (ApiException ex) {
            // Deterministic domain rollback: no ledger write committed, safe to release claim
            claimStore.releaseClaim(key, scope);
            throw ex;
        } catch (RuntimeException ex) {
            // Unexpected error: mark FAILED so blind retry requires investigation (409)
            claimStore.markFailed(key, scope, TimeConfig.nowMicros(clock));
            throw ex;
        }
    }

    private <T> IdempotencyResult<T> handleExisting(
            String key,
            String scope,
            String requestHash,
            Class<T> responseType
    ) {
        IdempotencyKeyEntity existing = claimStore.findExisting(key, scope)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_CONFLICT",
                        "Concurrent request with this Idempotency-Key just finished; please retry"
                ));

        if (!MessageDigest.isEqual(
                existing.getRequestHash().getBytes(StandardCharsets.UTF_8),
                requestHash.getBytes(StandardCharsets.UTF_8)
        )) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "IDEMPOTENCY_KEY_REUSED",
                    "Idempotency-Key was already used with a different request payload"
            );
        }

        return switch (existing.getState()) {
            case COMPLETED -> {
                T body = deserialize(existing.getResponseBodyJson(), responseType);
                int status = existing.getResponseStatus() != null ? existing.getResponseStatus() : 200;
                yield new IdempotencyResult<>(status, body, true);
            }
            case IN_PROGRESS -> throw new ApiException(
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_CONFLICT",
                    "A request with this Idempotency-Key is currently in progress"
            );
            case FAILED -> throw new ApiException(
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_PREVIOUSLY_FAILED",
                    "Previous request with this Idempotency-Key failed; inspect state or use a new key"
            );
        };
    }

    private String validateKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "MISSING_IDEMPOTENCY_KEY",
                    "Header Idempotency-Key is required"
            );
        }
        String trimmed = rawKey.trim();
        if (trimmed.length() < MIN_KEY_LENGTH || trimmed.length() > MAX_KEY_LENGTH) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key length must be between " + MIN_KEY_LENGTH + " and " + MAX_KEY_LENGTH
            );
        }
        return trimmed;
    }

    private String hashPayload(Object payload) {
        String json = serialize(payload);
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha256.digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Failed to serialize idempotency JSON payload", ex);
        }
    }

    private <T> T deserialize(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("Failed to deserialize stored idempotency response", ex);
        }
    }
}
