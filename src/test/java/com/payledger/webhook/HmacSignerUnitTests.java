package com.payledger.webhook;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HmacSignerUnitTests {

    @Test
    void verifiesValidSignatureWithAndWithoutPrefixAndRejectsTampering() {
        String secret = "super-secret-key";
        String body = "{\"transactionId\":\"tx_1\",\"accountId\":10,\"amountMinor\":50000}";

        String hex = HmacSigner.signHex(secret, body);
        String header = HmacSigner.signHeader(secret, body);

        assertThat(HmacSigner.verifyConstantTime(secret, body, header)).isTrue();
        assertThat(HmacSigner.verifyConstantTime(secret, body, hex)).isTrue();
        assertThat(HmacSigner.verifyConstantTime(secret, body + " ", header)).isFalse();
        assertThat(HmacSigner.verifyConstantTime("wrong-secret", body, header)).isFalse();
        assertThat(HmacSigner.verifyConstantTime(secret, body, "")).isFalse();
    }
}
