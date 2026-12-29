package com.ledgercore.ledger;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record StatementResponse(UUID accountId, int page, int size, long totalEntries, int totalPages,
                                List<Line> entries) {

    public record Line(UUID entryId, UUID transactionId, TransactionType transactionType, EntryType entryType,
                       BigDecimal amount, BigDecimal balanceAfter, Instant createdAt) {
    }
}
