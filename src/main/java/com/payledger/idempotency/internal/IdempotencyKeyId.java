package com.payledger.idempotency.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class IdempotencyKeyId implements Serializable {

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "scope", nullable = false, length = 64)
    private String scope;

    protected IdempotencyKeyId() {
    }

    public IdempotencyKeyId(String idempotencyKey, String scope) {
        this.idempotencyKey = idempotencyKey;
        this.scope = scope;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getScope() {
        return scope;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof IdempotencyKeyId that)) return false;
        return Objects.equals(idempotencyKey, that.idempotencyKey)
                && Objects.equals(scope, that.scope);
    }

    @Override
    public int hashCode() {
        return Objects.hash(idempotencyKey, scope);
    }
}
