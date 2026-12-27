package com.payledger.idempotency.internal;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

@Component
public class IdempotencyClaimStore {

    private final JdbcTemplate jdbcTemplate;
    private final IdempotencyKeyRepository repository;

    public IdempotencyClaimStore(JdbcTemplate jdbcTemplate, IdempotencyKeyRepository repository) {
        this.jdbcTemplate = jdbcTemplate;
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean tryClaim(String key, String scope, String requestHash, Instant now, Instant expiresAt) {
        Timestamp tsNow = Timestamp.from(now);
        Timestamp tsExpires = Timestamp.from(expiresAt);
        try {
            int inserted = jdbcTemplate.update("""
                    INSERT INTO idempotency_keys
                        (idempotency_key, scope, request_hash, state, expires_at, created_at, updated_at)
                    VALUES (?, ?, ?, 'IN_PROGRESS', ?, ?, ?)
                    """, key, scope, requestHash, tsExpires, tsNow, tsNow);
            return inserted == 1;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<IdempotencyKeyEntity> findExisting(String key, String scope) {
        return repository.findById(new IdempotencyKeyId(key, scope));
    }

    /**
     * Must run inside the SAME transaction as the ledger write so completion is atomic.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void markCompleted(String key, String scope, int status, String responseBodyJson, Instant now) {
        jdbcTemplate.update("""
                UPDATE idempotency_keys
                SET state = 'COMPLETED', response_status = ?, response_body_json = ?, updated_at = ?
                WHERE idempotency_key = ? AND scope = ?
                """, status, responseBodyJson, Timestamp.from(now), key, scope);
    }

    /**
     * Releases a claim after a clean domain rollback (ApiException) where zero money moved.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void releaseClaim(String key, String scope) {
        jdbcTemplate.update(
                "DELETE FROM idempotency_keys WHERE idempotency_key = ? AND scope = ? AND state = 'IN_PROGRESS'",
                key, scope
        );
    }

    /**
     * Marks unexpected failures as FAILED so blind retries return 409 rather than risking double-charge.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(String key, String scope, Instant now) {
        jdbcTemplate.update("""
                UPDATE idempotency_keys
                SET state = 'FAILED', updated_at = ?
                WHERE idempotency_key = ? AND scope = ? AND state = 'IN_PROGRESS'
                """, Timestamp.from(now), key, scope);
    }
}
