package com.ledgercore.ledger;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TransactionResponse(UUID id, TransactionType type, TransactionStatus status,
                                  UUID referenceTransactionId, UUID debitedAccountId, UUID creditedAccountId,
                                  BigDecimal amount, String currency, Instant createdAt) {
}
