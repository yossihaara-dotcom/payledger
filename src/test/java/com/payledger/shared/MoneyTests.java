package com.payledger.shared;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTests {

    @Test
    void acceptsVndAndPerformsExactArithmetic() {
        Money a = Money.positiveVnd(100_000L);
        Money b = Money.vnd(25_500L);

        assertThat(a.plus(b).amountMinor()).isEqualTo(125_500L);
        assertThat(a.minus(b).amountMinor()).isEqualTo(74_500L);
        assertThat(a.currency()).isEqualTo("VND");
    }

    @Test
    void rejectsNonVndCurrencyInMvp() {
        assertThatThrownBy(() -> new Money(100L, "USD"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getCode()).isEqualTo("UNSUPPORTED_CURRENCY");
                });
    }

    @Test
    void rejectsZeroOrNegativeForPositiveVnd() {
        assertThatThrownBy(() -> Money.positiveVnd(0L)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> Money.positiveVnd(-500L)).isInstanceOf(ApiException.class);
    }

    @Test
    void throwsOnLongOverflow() {
        Money max = Money.vnd(Long.MAX_VALUE);
        assertThatThrownBy(() -> max.plus(Money.vnd(1L))).isInstanceOf(ArithmeticException.class);
    }
}
