package com.payledger.outbox.internal;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class BackoffPolicyUnitTests {

    @Test
    void growsExponentiallyRespectsCapAndAppliesJitter() {
        assertThat(BackoffPolicy.computeDelay(1, 1.0)).isEqualTo(Duration.ofSeconds(2));
        assertThat(BackoffPolicy.computeDelay(2, 1.0)).isEqualTo(Duration.ofSeconds(4));
        assertThat(BackoffPolicy.computeDelay(3, 1.0)).isEqualTo(Duration.ofSeconds(8));
        assertThat(BackoffPolicy.computeDelay(20, 1.0)).isEqualTo(Duration.ofMinutes(5));
        assertThat(BackoffPolicy.computeDelay(2, 1.2)).isEqualTo(Duration.ofMillis(4800));
        assertThat(BackoffPolicy.computeDelay(2, 0.8)).isEqualTo(Duration.ofMillis(3200));
    }
}
