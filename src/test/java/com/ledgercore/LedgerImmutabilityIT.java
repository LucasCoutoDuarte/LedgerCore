package com.ledgercore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgercore.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class LedgerImmutabilityIT extends IntegrationTest {

    @Autowired
    private PlatformTransactionManager transactionManager;

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE ledger_entries SET amount = amount + 1",
            "DELETE FROM ledger_entries",
            "TRUNCATE ledger_entries"
    })
    void databaseRejectsAnyMutation(String sql) {
        createAccountWithBalance("10");
        int before = count("SELECT COUNT(*) FROM ledger_entries");

        assertThatThrownBy(() -> jdbc.execute(sql))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ledger_entries is append-only");

        assertThat(count("SELECT COUNT(*) FROM ledger_entries")).isEqualTo(before);
    }

    @Test
    void databaseRejectsUnbalancedTransactionAtCommit() {
        UUID account = createAccountWithBalance("10");
        UUID transactionId = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO transactions (id, idempotency_key, type, amount, currency, status, created_at)
                    VALUES (?, ?, 'DEPOSIT', 5, 'BRL', 'COMPLETED', now())""", transactionId, newKey());
            jdbc.update("""
                    INSERT INTO ledger_entries (id, transaction_id, account_id, entry_type, amount, balance_after,
                                                created_at)
                    VALUES (?, ?, ?, 'CREDIT', 5, 15, now())""", UUID.randomUUID(), transactionId, account);
        })).hasStackTraceContaining("is unbalanced by");

        assertThat(count("SELECT COUNT(*) FROM transactions WHERE id = ?", transactionId)).isZero();
    }
}
