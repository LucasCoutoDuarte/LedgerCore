package com.ledgercore.ledger;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReconciliationService {

    private final JdbcClient jdbc;

    ReconciliationService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * REPEATABLE READ: todas as consultas enxergam o mesmo snapshot, então movimentações em andamento
     * não geram divergências falsas.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    ReconciliationResponse reconcile() {
        Totals totals = jdbc.sql("""
                SELECT COALESCE(SUM(amount) FILTER (WHERE entry_type = 'DEBIT'), 0)  AS debits,
                       COALESCE(SUM(amount) FILTER (WHERE entry_type = 'CREDIT'), 0) AS credits,
                       (SELECT COUNT(*) FROM accounts)                               AS accounts
                  FROM ledger_entries
                """).query(Totals.class).single();

        List<ReconciliationResponse.AccountMismatch> mismatches = jdbc.sql("""
                SELECT a.id AS account_id, a.balance AS recorded_balance, COALESCE(l.balance, 0) AS ledger_balance
                  FROM accounts a
                  LEFT JOIN (SELECT account_id,
                                    SUM(CASE entry_type WHEN 'CREDIT' THEN amount ELSE -amount END) AS balance
                               FROM ledger_entries
                              GROUP BY account_id) l ON l.account_id = a.id
                 WHERE a.balance <> COALESCE(l.balance, 0)
                 ORDER BY a.id
                """).query(ReconciliationResponse.AccountMismatch.class).list();

        // Parte de transactions para também acusar uma transação sem nenhum lançamento.
        List<UUID> unbalanced = jdbc.sql("""
                SELECT t.id
                  FROM transactions t
                  LEFT JOIN ledger_entries e ON e.transaction_id = t.id
                 GROUP BY t.id
                HAVING COUNT(e.id) = 0
                    OR SUM(CASE e.entry_type WHEN 'DEBIT' THEN e.amount ELSE -e.amount END) <> 0
                 ORDER BY t.id
                """).query(UUID.class).list();

        boolean consistent = totals.debits().compareTo(totals.credits()) == 0
                && mismatches.isEmpty() && unbalanced.isEmpty();
        return new ReconciliationResponse(consistent, totals.debits(), totals.credits(), totals.accounts(),
                mismatches, unbalanced);
    }

    private record Totals(BigDecimal debits, BigDecimal credits, long accounts) {
    }
}
