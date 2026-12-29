package com.ledgercore.ledger;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record ReconciliationResponse(boolean consistent, BigDecimal totalDebits, BigDecimal totalCredits,
                                     long accountsChecked, List<AccountMismatch> accountMismatches,
                                     List<UUID> unbalancedTransactions) {

    public record AccountMismatch(UUID accountId, BigDecimal recordedBalance, BigDecimal ledgerBalance) {
    }
}
