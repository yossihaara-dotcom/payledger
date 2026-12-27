package com.payledger.outbox.internal;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Exponential backoff with +/-20% jitter to avoid thundering herd retries.
 */
final class BackoffPolicy {

    private static final Duration BASE_DELAY = Duration.ofSeconds(2);
    private static final Duration MAX_DELAY = Duration.ofMinutes(5);

    private BackoffPolicy() {
    }

    static Duration computeDelay(int attemptNumber) {
        return computeDelay(attemptNumber, ThreadLocalRandom.current().nextDouble(0.8, 1.2));
    }

    static Duration computeDelay(int attemptNumber, double jitterFactor) {
        int exponent = Math.max(0, Math.min(attemptNumber - 1, 10));
        long rawMillis = BASE_DELAY.toMillis() * (1L << exponent);
        long cappedMillis = Math.min(rawMillis, MAX_DELAY.toMillis());
        long jitteredMillis = Math.max(500L, Math.round(cappedMillis * jitterFactor));
        return Duration.ofMillis(jitteredMillis);
    }
}
