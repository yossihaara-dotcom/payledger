package com.payledger.shared;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * Truncates to microseconds to match MariaDB/MySQL DATETIME(6) precision
     * and keep Keyset pagination cursors bit-exact.
     */
    public static Instant nowMicros(Clock clock) {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }
}
