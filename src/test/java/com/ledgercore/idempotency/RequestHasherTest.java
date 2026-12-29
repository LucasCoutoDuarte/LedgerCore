package com.ledgercore.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RequestHasherTest {

    @Test
    void producesStableSha256Hex() {
        assertThat(RequestHasher.hash("DEPOSIT", "{\"amount\":1}"))
                .matches("[0-9a-f]{64}")
                .isEqualTo(RequestHasher.hash("DEPOSIT", "{\"amount\":1}"));
    }

    @Test
    void changesWithPayloadAndWithOperation() {
        String hash = RequestHasher.hash("DEPOSIT", "{\"amount\":1}");

        assertThat(RequestHasher.hash("DEPOSIT", "{\"amount\":2}")).isNotEqualTo(hash);
        assertThat(RequestHasher.hash("TRANSFER", "{\"amount\":1}")).isNotEqualTo(hash);
    }
}
