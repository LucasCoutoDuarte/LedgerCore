package com.ledgercore.outbox;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.ledgercore.ledger.EntryType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Contrato publicado no RabbitMQ; {@code eventType} no JSON identifica o tipo concreto. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "eventType")
@JsonSubTypes({
        @JsonSubTypes.Type(value = LedgerEvent.DepositCompleted.class, name = "DepositCompleted"),
        @JsonSubTypes.Type(value = LedgerEvent.TransferCompleted.class, name = "TransferCompleted"),
        @JsonSubTypes.Type(value = LedgerEvent.TransactionReversed.class, name = "TransactionReversed")
})
public sealed interface LedgerEvent {

    UUID eventId();

    UUID transactionId();

    BigDecimal amount();

    String currency();

    List<Movement> movements();

    Instant occurredAt();

    /** Efeito do evento sobre uma conta de cliente. */
    record Movement(UUID accountId, EntryType entryType, BigDecimal balanceAfter) {
    }

    record DepositCompleted(UUID eventId, UUID transactionId, BigDecimal amount, String currency,
                            List<Movement> movements, Instant occurredAt) implements LedgerEvent {
    }

    record TransferCompleted(UUID eventId, UUID transactionId, BigDecimal amount, String currency,
                             List<Movement> movements, Instant occurredAt) implements LedgerEvent {
    }

    record TransactionReversed(UUID eventId, UUID transactionId, UUID originalTransactionId, BigDecimal amount,
                               String currency, List<Movement> movements, Instant occurredAt) implements LedgerEvent {
    }
}
