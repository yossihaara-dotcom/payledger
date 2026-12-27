package com.payledger.shared;

import java.util.Objects;

/**
 * Immutable money representation in minor units (VND only for MVP).
 * Prohibits floating-point arithmetic.
 */
public record Money(long amountMinor, String currency) {

    public static final String DEFAULT_CURRENCY = "VND";

    public Money {
        Objects.requireNonNull(currency, "currency must not be null");
        String normalized = currency.trim().toUpperCase();
        if (!DEFAULT_CURRENCY.equals(normalized)) {
            throw new ApiException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "UNSUPPORTED_CURRENCY",
                    "Only VND currency is supported in MVP"
            );
        }
        currency = normalized;
    }

    public static Money vnd(long amountMinor) {
        return new Money(amountMinor, DEFAULT_CURRENCY);
    }

    public static Money positiveVnd(long amountMinor) {
        if (amountMinor <= 0) {
            throw new ApiException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "INVALID_AMOUNT",
                    "Amount must be greater than 0"
            );
        }
        return vnd(amountMinor);
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(this.amountMinor, other.amountMinor), this.currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(this.amountMinor, other.amountMinor), this.currency);
    }

    public boolean isPositive() {
        return amountMinor > 0;
    }

    public boolean isNegative() {
        return amountMinor < 0;
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other money must not be null");
        if (!this.currency.equals(other.currency)) {
            throw new ApiException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "CURRENCY_MISMATCH",
                    "Cannot combine different currencies: " + this.currency + " vs " + other.currency
            );
        }
    }
}
