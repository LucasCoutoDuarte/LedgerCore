package com.ledgercore.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgercore.ledger.EntryType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

@JsonTest
class LedgerEventJsonTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void roundTripsThroughTheSealedInterfaceWithoutLosingPrecision() throws Exception {
        LedgerEvent event = new LedgerEvent.TransactionReversed(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("123456789012345.6789"), "BRL",
                List.of(new LedgerEvent.Movement(UUID.randomUUID(), EntryType.DEBIT, new BigDecimal("0.0001"))),
                Instant.parse("2026-01-02T03:04:05.123456Z"));

        String json = objectMapper.writeValueAsString(event);

        assertThat(json).contains("\"eventType\":\"TransactionReversed\"", "123456789012345.6789");
        assertThat(objectMapper.readValue(json, LedgerEvent.class)).isEqualTo(event);
    }
}
